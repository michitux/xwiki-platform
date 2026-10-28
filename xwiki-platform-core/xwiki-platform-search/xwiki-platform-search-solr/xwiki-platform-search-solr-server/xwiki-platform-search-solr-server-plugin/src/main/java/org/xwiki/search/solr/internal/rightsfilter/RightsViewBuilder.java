/*
 * See the NOTICE file distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as
 * published by the Free Software Foundation; either version 2.1 of
 * the License, or (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this software; if not, write to the Free
 * Software Foundation, Inc., 51 Franklin St, Fifth Floor, Boston, MA
 * 02110-1301 USA, or see the FSF site: http://www.fsf.org.
 */
package org.xwiki.search.solr.internal.rightsfilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xwiki.security.settlement.internal.RuleToken;

/**
 * Builds the {@link RightsView} of a searcher from the indexed data: the rules indexed in the {@code acl_rules} field
 * of the live documents, and the {@code docref} values of each segment.
 * <p>
 * TODO: this first version rebuilds everything from scratch for every new searcher, which costs a scan of all the
 * segments at every commit and drops every computed verdict. The full design (see the "Solr rights" proposal):
 * <ul>
 * <li>keep the decoded rules of each segment as long as the segment lives (keyed by its core cache key) and only scan
 * the new segments, re-checking the live documents of the known rule rows to detect updates and deletions;</li>
 * <li>keep the entity list and the verdicts at the level of the core, and classify the detected changes: an unchanged
 * re-indexed rule row changes nothing, a change of a leaf entity is applied locally (append the entity, repoint the
 * ordinals of its document or space range, clear one verdict slot), a rule change on a non-leaf entity drops the
 * verdicts and a new non-leaf entity rebuilds the entity list;</li>
 * <li>keep the per-segment {@code docref} ordinal arrays across searchers and patch copies of them from a change log;
 * </li>
 * <li>build the arrays with a merge-join of the sorted keys and the sorted terms instead of hash lookups.</li>
 * </ul>
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsViewBuilder
{
    /** The field holding the reference of the document of each row. */
    public static final String DOCREF_FIELD = "docref";

    /** The field holding the encoded rules declared by a document. */
    public static final String RULES_FIELD = "acl_rules";

    private static final Logger LOGGER = LoggerFactory.getLogger(RightsViewBuilder.class);

    private RightsViewBuilder()
    {
    }

    /**
     * @param reader the reader of the searcher
     * @return the view of the searcher
     * @throws IOException if the index can't be read
     */
    public static RightsView build(IndexReader reader) throws IOException
    {
        Map<String, List<RuleToken>> rulesByKey = new HashMap<>();
        Set<String> wikiKeys = new HashSet<>();
        for (LeafReaderContext leaf : reader.leaves()) {
            readRules(leaf.reader(), rulesByKey);
            readWikis(leaf.reader(), wikiKeys);
        }
        for (String key : rulesByKey.keySet()) {
            String wikiKey = EntityKeys.getWikiKey(key);
            if (wikiKey != null) {
                wikiKeys.add(wikiKey);
            }
        }

        // Create the entities: every wiki, and every entity that declares rules.
        List<String> keys = new ArrayList<>(wikiKeys);
        for (String key : rulesByKey.keySet()) {
            if (!wikiKeys.contains(key) && EntityKeys.getWikiKey(key) != null) {
                keys.add(key);
            }
        }
        Map<String, Integer> entityIndexes = new HashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            entityIndexes.put(keys.get(i), i);
        }
        List<RightsEntity> entities = new ArrayList<>(keys.size());
        for (String key : keys) {
            entities.add(createEntity(key, rulesByKey.getOrDefault(key, List.of()), entityIndexes));
        }

        List<LeafReaderContext> leaves = reader.leaves();
        int[][] ordToEntity = new int[leaves.size()][];
        for (LeafReaderContext leaf : leaves) {
            ordToEntity[leaf.ord] = buildOrdToEntity(leaf.reader(), entityIndexes);
        }

        return new RightsView(entities, entityIndexes, ordToEntity);
    }

    private static void readRules(LeafReader reader, Map<String, List<RuleToken>> rulesByKey) throws IOException
    {
        SortedSetDocValues rules = DocValues.getSortedSet(reader, RULES_FIELD);
        SortedDocValues docRefs = DocValues.getSorted(reader, DOCREF_FIELD);
        Bits liveDocs = reader.getLiveDocs();
        for (int doc = rules.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = rules.nextDoc()) {
            if (liveDocs != null && !liveDocs.get(doc)) {
                continue;
            }
            for (int i = 0; i < rules.docValueCount(); i++) {
                String encoded = rules.lookupOrd(rules.nextOrd()).utf8ToString();
                RuleToken token = decode(encoded);
                if (token == null) {
                    // Fail closed on the document holding the invalid rule.
                    LOGGER.warn("Invalid rule [{}], hiding the document holding it", encoded);
                    token = RuleToken.opaque(getDocRef(docRefs, doc), 0);
                }
                rulesByKey.computeIfAbsent(token.getEntityKey(), key -> new ArrayList<>()).add(token);
            }
        }
    }

    private static RuleToken decode(String encoded)
    {
        try {
            RuleToken token = RuleToken.decode(encoded);
            return EntityKeys.getWikiKey(token.getEntityKey()) != null ? token : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String getDocRef(SortedDocValues docRefs, int doc) throws IOException
    {
        if (docRefs.advanceExact(doc)) {
            return docRefs.lookupOrd(docRefs.ordValue()).utf8ToString();
        }

        // Without a document reference, the row is hidden anyway.
        return "";
    }

    private static void readWikis(LeafReader reader, Set<String> wikiKeys) throws IOException
    {
        TermsEnum terms = DocValues.getSorted(reader, DOCREF_FIELD).termsEnum();
        String lastWikiKey = null;
        for (BytesRef term = terms.next(); term != null; term = terms.next()) {
            String docRef = term.utf8ToString();
            // Terms are sorted, so the documents of a wiki are contiguous.
            if (lastWikiKey == null || !docRef.startsWith(lastWikiKey)) {
                lastWikiKey = EntityKeys.getWikiKey(docRef);
                if (lastWikiKey != null) {
                    wikiKeys.add(lastWikiKey);
                }
            }
        }
    }

    private static RightsEntity createEntity(String key, List<RuleToken> tokens, Map<String, Integer> entityIndexes)
    {
        List<RuleToken> sortedTokens = new ArrayList<>(tokens);
        sortedTokens.sort(Comparator.comparingInt(RuleToken::getSequence));
        List<EntityRule> rules = new ArrayList<>(sortedTokens.size());
        boolean opaque = false;
        for (RuleToken token : sortedTokens) {
            if (token.isOpaque()) {
                opaque = true;
            } else {
                rules.add(new EntityRule(token));
            }
        }

        return new RightsEntity(key, rules, opaque, getParent(key, entityIndexes));
    }

    private static int getParent(String key, Map<String, Integer> entityIndexes)
    {
        for (String ancestorKey : EntityKeys.getAncestorKeys(key)) {
            Integer index = entityIndexes.get(ancestorKey);
            if (index != null) {
                return index;
            }
        }

        return -1;
    }

    private static int[] buildOrdToEntity(LeafReader reader, Map<String, Integer> entityIndexes) throws IOException
    {
        SortedDocValues docRefs = DocValues.getSorted(reader, DOCREF_FIELD);
        int[] ordToEntity = new int[docRefs.getValueCount()];
        TermsEnum terms = docRefs.termsEnum();
        int ord = 0;
        for (BytesRef term = terms.next(); term != null; term = terms.next()) {
            String docRef = term.utf8ToString();
            Integer entity = entityIndexes.get(docRef);
            ordToEntity[ord++] = entity != null ? entity : getParent(docRef, entityIndexes);
        }

        return ordToEntity;
    }
}

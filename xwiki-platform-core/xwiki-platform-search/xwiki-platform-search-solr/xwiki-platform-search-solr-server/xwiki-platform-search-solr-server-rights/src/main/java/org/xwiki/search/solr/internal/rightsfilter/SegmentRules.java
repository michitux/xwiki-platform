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
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.FixedBitSet;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;

/**
 * The rights data of one segment that doesn't depend on the other segments: the rules indexed by each of its rows,
 * whether deleted or not, and the wikis of its rows. A segment never changes, only the deletion of its rows does, so
 * this data is read once and kept as long as the segment lives. The rules themselves are shared with the other
 * segments through the {@link RuleDictionary} of the core.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class SegmentRules
{
    private final int[] docs;

    private final IndexedRule[][] rules;

    private final Set<String> wikiKeys;

    private SegmentRules(int[] docs, IndexedRule[][] rules, Set<String> wikiKeys)
    {
        this.docs = docs;
        this.rules = rules;
        this.wikiKeys = wikiKeys;
    }

    /**
     * @param reader the reader of the segment
     * @param dictionary the rules of the core, which get a reference for each row holding them
     * @return the rules and the wikis of the segment
     * @throws IOException if the segment can't be read
     */
    public static SegmentRules read(LeafReader reader, RuleDictionary dictionary) throws IOException
    {
        List<Integer> docs = new ArrayList<>();
        List<IndexedRule[]> rules = new ArrayList<>();
        SortedSetDocValues values = DocValues.getSortedSet(reader, RightsViewBuilder.RULES_FIELD);
        SortedDocValues docRefs = DocValues.getSorted(reader, RightsViewBuilder.DOCREF_FIELD);
        // The rule of each ordinal of the segment, so that a value held by many rows is looked up once. Values that
        // can't be decoded are looked up for each row, as their rule depends on the document of the row.
        IndexedRule[] ordRules = new IndexedRule[(int) values.getValueCount()];
        boolean[] invalidOrds = new boolean[ordRules.length];
        for (int doc = values.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = values.nextDoc()) {
            IndexedRule[] rowRules = new IndexedRule[values.docValueCount()];
            for (int i = 0; i < rowRules.length; i++) {
                int ord = (int) values.nextOrd();
                IndexedRule rule = ordRules[ord];
                if (rule != null) {
                    rule.retain();
                } else if (!invalidOrds[ord]) {
                    rule = dictionary.retain(values.lookupOrd(ord).utf8ToString());
                    ordRules[ord] = rule;
                    invalidOrds[ord] = rule == null;
                }
                if (rule == null) {
                    rule = dictionary.retainInvalid(getDocRef(docRefs, doc), values.lookupOrd(ord).utf8ToString());
                }
                rowRules[i] = rule;
            }
            docs.add(doc);
            rules.add(rowRules);
        }

        return new SegmentRules(docs.stream().mapToInt(Integer::intValue).toArray(),
            rules.toArray(new IndexedRule[0][]), readWikis(reader));
    }

    private static String getDocRef(SortedDocValues docRefs, int doc) throws IOException
    {
        if (docRefs.advanceExact(doc)) {
            return docRefs.lookupOrd(docRefs.ordValue()).utf8ToString();
        }

        // Without a document reference, the row is hidden anyway.
        return "";
    }

    private static Set<String> readWikis(LeafReader reader) throws IOException
    {
        Set<String> wikiKeys = new HashSet<>();
        TermsEnum terms = DocValues.getSorted(reader, RightsViewBuilder.DOCREF_FIELD).termsEnum();
        // The terms are sorted, so the documents of a wiki are contiguous: skip to the first term after the wiki.
        BytesRef term = terms.next();
        while (term != null) {
            String key = term.utf8ToString();
            String wikiKey = EntityKeys.isValid(key) ? EntityKeys.getWikiKey(key) : null;
            if (wikiKey == null) {
                term = terms.next();
            } else {
                wikiKeys.add(wikiKey);
                // The wiki key ends with the (ASCII) wiki separator, so incrementing it gives the smallest key after
                // all the keys starting with the wiki key.
                BytesRef next = new BytesRef(wikiKey);
                next.bytes[next.offset + next.length - 1]++;
                term = terms.seekCeil(next) == TermsEnum.SeekStatus.END ? null : terms.term();
            }
        }

        return Collections.unmodifiableSet(wikiKeys);
    }

    /**
     * @param liveDocs the live documents of the segment, {@code null} if none is deleted
     * @return the rows with rules (by index) that are live
     */
    public FixedBitSet getLiveRows(Bits liveDocs)
    {
        FixedBitSet live = new FixedBitSet(this.docs.length);
        for (int row = 0; row < this.docs.length; row++) {
            if (liveDocs == null || liveDocs.get(this.docs[row])) {
                live.set(row);
            }
        }
        return live;
    }

    /**
     * Count the given rows as live (or not live anymore) in the rules they hold.
     *
     * @param rows the rows with rules, by index
     * @param delta 1 if the rows became live, -1 if they aren't live anymore
     * @param touchedEntities collects the keys of the entities of the rules
     */
    public void addLiveRows(FixedBitSet rows, int delta, Set<String> touchedEntities)
    {
        for (int row = 0; row < rows.length(); row++) {
            if (rows.get(row)) {
                for (IndexedRule rule : this.rules[row]) {
                    rule.addLiveRows(delta);
                    touchedEntities.add(rule.getEntityKey());
                }
            }
        }
    }

    /**
     * Remove the references of the rows of the segment to their rules, when the segment is gone.
     *
     * @param dictionary the rules of the core
     */
    public void release(RuleDictionary dictionary)
    {
        for (IndexedRule[] rowRules : this.rules) {
            for (IndexedRule rule : rowRules) {
                dictionary.release(rule);
            }
        }
    }

    /**
     * @return the keys of the wikis of the rows of the segment, deleted or not
     */
    public Set<String> getWikiKeys()
    {
        return this.wikiKeys;
    }
}

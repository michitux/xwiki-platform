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
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.FixedBitSet;
import org.apache.lucene.util.StringHelper;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;

/**
 * Builds the {@link RightsView} of each searcher of a core from the indexed data: the rules indexed in the
 * {@code acl_rules} field of the live rows, and the {@code docref} values of each segment.
 * <p>
 * The builder keeps its state between the searchers of the core, so that a commit only costs what it changes:
 * <ul>
 * <li>the rules of each segment are read once, as long as the segment lives, and each distinct rule is decoded once
 * for all the segments ({@link RuleDictionary});</li>
 * <li>each rule counts the live rows holding it, updated from the rows of the new and removed segments, and the rows
 * deleted since the last searcher: only the entities of these rows are compared, so that content changes, re-indexing
 * rows with the same rules and merging segments keep the {@link RightsGeneration};</li>
 * <li>the entities are numbered and arranged by an {@link EntityTree}, which keeps their indexes across generations:
 * the ordinal arrays of the existing segments are patched over the documents of the new entities only;</li>
 * <li>the ordinal arrays of new segments are built by a merge-join of the sorted terms with the sorted entity keys
 * ({@link EntityTree.Cursor}).</li>
 * </ul>
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsViewBuilder
{
    /** The field holding the reference of the document of each row. */
    public static final String DOCREF_FIELD = RightsFilterContract.FIELD_DOC_REF;

    /** The field holding the encoded rules declared by a document. */
    public static final String RULES_FIELD = RightsFilterContract.FIELD_ACL_RULES;

    private final RightsVerdicts verdicts;

    /** The data of the segments of the last searcher, by core cache key. */
    private Map<Object, SegmentState> segments = new HashMap<>();

    /** Volatile since queries look up the subjects of the rules (see {@link #findSubject(String)}). */
    private volatile RuleDictionary dictionary = new RuleDictionary();

    private final EntityTree tree = new EntityTree();

    /**
     * The data of a segment: its rules, the rows with rules that were live in the last searcher, and its ordinal array
     * for the current entities.
     */
    private static final class SegmentState
    {
        private final SegmentRules rules;

        private FixedBitSet liveRows;

        private int[] ordToEntity;

        SegmentState(SegmentRules rules)
        {
            this.rules = rules;
        }
    }

    /**
     * Use a verdict cache of the default size.
     */
    public RightsViewBuilder()
    {
        this(new RightsVerdicts());
    }

    /**
     * @param verdicts the cache of the verdicts of the requesters
     */
    public RightsViewBuilder(RightsVerdicts verdicts)
    {
        this.verdicts = verdicts;
    }

    /**
     * @param key the key of a user or group
     * @return the reference of the user or group shared by the rules matching it, or {@code null} if no rule matches
     *     it; can be called concurrently with {@link #build(IndexReader)}
     */
    public DocumentReference findSubject(String key)
    {
        return this.dictionary.findSubject(key);
    }

    /**
     * Build the view of a new searcher, reusing what was computed for the previous searchers.
     *
     * @param reader the reader of the searcher
     * @return the view of the searcher
     * @throws IOException if the index can't be read
     */
    public synchronized RightsView build(IndexReader reader) throws IOException
    {
        try {
            return update(reader);
        } catch (IOException | RuntimeException e) {
            // Start again from scratch at the next searcher, as the state may be partially updated.
            this.segments = new HashMap<>();
            this.dictionary = new RuleDictionary();
            this.tree.reset();
            throw e;
        }
    }

    private RightsView update(IndexReader reader) throws IOException
    {
        List<LeafReaderContext> leaves = reader.leaves();
        SegmentState[] leafStates = new SegmentState[leaves.size()];
        Set<String> touchedEntities = new HashSet<>();
        updateSegments(leaves, leafStates, touchedEntities);

        Set<String> wikiKeys = new TreeSet<>();
        for (SegmentState state : leafStates) {
            wikiKeys.addAll(state.rules.getWikiKeys());
        }

        RuleDictionary currentDictionary = this.dictionary;
        List<Integer> addedEntities = this.tree.apply(touchedEntities, wikiKeys, new EntityTree.LiveRules()
        {
            @Override
            public List<IndexedRule> get(String entityKey)
            {
                return currentDictionary.getLiveRules(entityKey);
            }

            @Override
            public Collection<String> getEntityKeys()
            {
                return currentDictionary.getLiveEntityKeys();
            }
        });
        if (addedEntities == null) {
            // The entities were numbered again.
            for (SegmentState state : leafStates) {
                state.ordToEntity = null;
            }
            addedEntities = List.of();
        }

        int[][] ordToEntity = new int[leaves.size()][];
        for (LeafReaderContext leaf : leaves) {
            SegmentState state = leafStates[leaf.ord];
            SortedDocValues docRefs = DocValues.getSorted(leaf.reader(), DOCREF_FIELD);
            if (state.ordToEntity == null) {
                state.ordToEntity = buildOrdToEntity(docRefs);
            } else if (!addedEntities.isEmpty()) {
                state.ordToEntity = patchOrdToEntity(state.ordToEntity, docRefs, addedEntities);
            }
            ordToEntity[leaf.ord] = state.ordToEntity;
        }

        return new RightsView(this.tree.getGeneration(), ordToEntity, this.verdicts);
    }

    /**
     * Get the state of each segment of the searcher, reading the new segments, and update the number of live rows of
     * each rule: the rules of the new segments are counted before the rules of the removed ones are discounted, so
     * that the rules of merged segments stay known.
     */
    private void updateSegments(List<LeafReaderContext> leaves, SegmentState[] leafStates,
        Set<String> touchedEntities) throws IOException
    {
        Map<Object, SegmentState> newSegments = new HashMap<>();
        for (LeafReaderContext leaf : leaves) {
            LeafReader leafReader = leaf.reader();
            Object key = getSegmentKey(leafReader);
            SegmentState state = this.segments.get(key);
            if (state == null) {
                state = new SegmentState(SegmentRules.read(leafReader, this.dictionary));
                state.liveRows = new FixedBitSet(0);
            }
            FixedBitSet liveRows = state.rules.getLiveRows(leafReader.getLiveDocs());
            if (!liveRows.equals(state.liveRows)) {
                updateLiveRows(state, liveRows, touchedEntities);
            }
            newSegments.put(key, state);
            leafStates[leaf.ord] = state;
        }
        for (Map.Entry<Object, SegmentState> entry : this.segments.entrySet()) {
            if (!newSegments.containsKey(entry.getKey())) {
                SegmentState state = entry.getValue();
                state.rules.addLiveRows(state.liveRows, -1, touchedEntities);
                state.rules.release(this.dictionary);
            }
        }
        this.segments = newSegments;
    }

    private static void updateLiveRows(SegmentState state, FixedBitSet liveRows, Set<String> touchedEntities)
    {
        FixedBitSet previous = FixedBitSet.ensureCapacity(state.liveRows, liveRows.length());
        // Rows of a segment are only ever deleted, but count both ways to not depend on it.
        FixedBitSet deleted = previous.clone();
        deleted.andNot(liveRows);
        FixedBitSet added = liveRows.clone();
        added.andNot(previous);
        state.rules.addLiveRows(deleted, -1, touchedEntities);
        state.rules.addLiveRows(added, 1, touchedEntities);
        state.liveRows = liveRows;
    }

    private static Object getSegmentKey(LeafReader reader)
    {
        IndexReader.CacheHelper cacheHelper = reader.getCoreCacheHelper();
        // Without a cache helper, the data of the segment is only reused for the same reader.
        return cacheHelper != null ? cacheHelper.getKey() : reader;
    }

    /**
     * Map each term to the lowest entity declaring rights for it.
     */
    private int[] buildOrdToEntity(SortedDocValues docRefs) throws IOException
    {
        int[] ordToEntity = new int[docRefs.getValueCount()];
        EntityTree.Cursor cursor = this.tree.cursor();
        TermsEnum terms = docRefs.termsEnum();
        int ord = 0;
        for (BytesRef term = terms.next(); term != null; term = terms.next()) {
            ordToEntity[ord++] = cursor.entityOf(term);
        }

        return ordToEntity;
    }

    /**
     * Point the terms of the added entities to them, where they are deeper than the current entity of the term.
     *
     * @return the patched copy of the array, or the array itself if no term changed
     */
    private int[] patchOrdToEntity(int[] ordToEntity, SortedDocValues docRefs, List<Integer> addedEntities)
        throws IOException
    {
        List<RightsEntity> entities = this.tree.getEntities();
        int[] patched = ordToEntity;
        TermsEnum terms = docRefs.termsEnum();
        for (int entity : addedEntities) {
            BytesRef prefix = new BytesRef(entities.get(entity).getKey());
            if (entities.get(entity).isDocument()) {
                if (terms.seekExact(prefix)) {
                    patched = repoint(patched, ordToEntity, (int) terms.ord(), entity, entities);
                }
            } else if (terms.seekCeil(prefix) != TermsEnum.SeekStatus.END) {
                for (BytesRef term = terms.term(); term != null && StringHelper.startsWith(term, prefix);
                    term = terms.next())
                {
                    patched = repoint(patched, ordToEntity, (int) terms.ord(), entity, entities);
                }
            }
        }

        return patched;
    }

    private static int[] repoint(int[] patched, int[] original, int ord, int entity, List<RightsEntity> entities)
    {
        int current = patched[ord];
        // Both keys are prefixes of the term (or equal to it): the longest is the deepest entity.
        if (current >= 0 && entities.get(current).getKey().length() >= entities.get(entity).getKey().length()) {
            return patched;
        }

        // The array is shared with the views of the previous searchers: change a copy.
        int[] result = patched == original ? original.clone() : patched;
        result[ord] = entity;
        return result;
    }
}

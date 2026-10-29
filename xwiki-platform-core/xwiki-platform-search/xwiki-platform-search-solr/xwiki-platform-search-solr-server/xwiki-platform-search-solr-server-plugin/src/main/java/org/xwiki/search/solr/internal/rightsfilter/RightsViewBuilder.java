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
import java.util.Arrays;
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
 * <li>the entities keep their index across generations: new ones are appended and the ordinal arrays of the existing
 * segments are patched over the documents of the new entities only, while entities without rules anymore are kept as
 * empty tombstones until they're too many and the indexes are compacted;</li>
 * <li>the ordinal arrays of new segments are built by a merge-join of the sorted terms with the sorted entity keys;
 * </li>
 * <li>each new generation records the entities that changed ({@link EntityChanges}), so that the verdicts of the
 * requesters are updated instead of computed again ({@link RightsVerdicts}).</li>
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

    /**
     * Compact the entity indexes when more than this ratio of the entities lost their rules, and more than
     * {@link #MIN_COMPACTED_TOMBSTONES}.
     */
    private static final double MAX_TOMBSTONE_RATIO = 0.25;

    private static final int MIN_COMPACTED_TOMBSTONES = 1000;

    /**
     * The number of changed entities that are remembered to update verdicts of older generations: older verdicts are
     * computed again.
     */
    private static final int MAX_REMEMBERED_CHANGES = 10_000;

    private final RightsVerdicts verdicts;

    /** The data of the segments of the last searcher, by core cache key. */
    private Map<Object, SegmentState> segments = new HashMap<>();

    private RuleDictionary dictionary = new RuleDictionary();

    /** The key of each entity, by index. */
    private List<String> keys = new ArrayList<>();

    /** The index of each entity, by key, replaced (not modified) when entities are added. */
    private Map<String, Integer> indexes = new HashMap<>();

    /** The entities, replaced (not modified) when they change. */
    private List<RightsEntity> entities = new ArrayList<>();

    /** The live rules of each entity, in evaluation order, by index. */
    private List<List<IndexedRule>> entityRules = new ArrayList<>();

    /** The entity keys in byte order, with the index of each and whether it's a wiki or a space. */
    private BytesRef[] sortedKeys = new BytesRef[0];

    private int[] sortedIndexes = new int[0];

    private boolean[] sortedContainers = new boolean[0];

    private RightsGeneration generation = new RightsGeneration(List.of(), Map.of(), this.sortedKeys,
        this.sortedIndexes, new EntityChanges(0, null, null));

    /** {@code true} when the entities are numbered from scratch, which the verdicts can't be updated over. */
    private boolean renumbered = true;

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
            resetEntities();
            throw e;
        }
    }

    private void resetEntities()
    {
        this.keys = new ArrayList<>();
        this.indexes = new HashMap<>();
        this.entities = new ArrayList<>();
        this.entityRules = new ArrayList<>();
        this.renumbered = true;
        for (SegmentState state : this.segments.values()) {
            state.ordToEntity = null;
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

        List<Integer> addedEntities = List.of();
        if (!touchedEntities.isEmpty() || !this.indexes.keySet().containsAll(wikiKeys)) {
            addedEntities = updateEntities(touchedEntities, wikiKeys);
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

        return new RightsView(this.generation, ordToEntity, this.verdicts);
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
     * Update the entities whose live rules may have changed, and add the new wikis.
     *
     * @return the indexes of the entities added without changing the indexes of the existing ones, to patch the
     *     existing ordinal arrays with
     */
    private List<Integer> updateEntities(Set<String> touchedEntities, Set<String> wikiKeys)
    {
        Map<Integer, List<IndexedRule>> changedEntities = new HashMap<>();
        Set<String> newKeys = getNewKeys(touchedEntities, wikiKeys, changedEntities);
        if (newKeys.isEmpty() && changedEntities.isEmpty()) {
            // Only rows moved (re-indexed with the same rules, merged segments): keep everything.
            return List.of();
        }

        if (needsCompaction(changedEntities)) {
            // Number all the entities again, without the ones that don't declare rules anymore.
            resetEntities();
            changedEntities.clear();
            newKeys = getNewKeys(this.dictionary.getLiveEntityKeys(), wikiKeys, changedEntities);
        }

        List<Integer> addedEntities = new ArrayList<>(newKeys.size());
        if (!this.renumbered) {
            for (int i = 0; i < newKeys.size(); i++) {
                addedEntities.add(this.keys.size() + i);
            }
        }

        applyChanges(newKeys, changedEntities);

        return addedEntities;
    }

    /**
     * Compare the live rules of the touched entities with their current rules.
     *
     * @param changedEntities collects the known entities whose rules changed, with their new rules
     * @return the new wikis and the new entities declaring rules, sorted
     */
    private Set<String> getNewKeys(Set<String> touchedEntities, Set<String> wikiKeys,
        Map<Integer, List<IndexedRule>> changedEntities)
    {
        Set<String> newKeys = new TreeSet<>();
        for (String wikiKey : wikiKeys) {
            if (!this.indexes.containsKey(wikiKey)) {
                newKeys.add(wikiKey);
            }
        }
        for (String key : touchedEntities) {
            List<IndexedRule> rules = this.dictionary.getLiveRules(key);
            Integer index = this.indexes.get(key);
            if (index == null) {
                if (!rules.isEmpty() && EntityKeys.getWikiKey(key) != null) {
                    newKeys.add(key);
                }
            } else if (!rules.equals(this.entityRules.get(index))) {
                changedEntities.put(index, rules);
            }
        }
        return newKeys;
    }

    /**
     * @return {@code true} if the entities that aren't wikis and don't declare rules anymore are too many
     */
    private boolean needsCompaction(Map<Integer, List<IndexedRule>> changedEntities)
    {
        int tombstones = 0;
        for (int index = 0; index < this.keys.size(); index++) {
            List<IndexedRule> rules = changedEntities.getOrDefault(index, this.entityRules.get(index));
            if (rules.isEmpty() && this.entities.get(index).getKind() != EntityKeys.Kind.WIKI) {
                tombstones++;
            }
        }
        return tombstones > MIN_COMPACTED_TOMBSTONES && tombstones > MAX_TOMBSTONE_RATIO * this.keys.size();
    }

    private void applyChanges(Set<String> newKeys, Map<Integer, List<IndexedRule>> changedEntities)
    {
        // Copy what the views of the previous searchers use, before changing it.
        List<String> newKeyList = new ArrayList<>(this.keys);
        Map<String, Integer> newIndexes = new HashMap<>(this.indexes);
        List<List<IndexedRule>> newEntityRules = new ArrayList<>(this.entityRules);
        for (String key : newKeys) {
            newIndexes.put(key, newKeyList.size());
            newKeyList.add(key);
            newEntityRules.add(this.dictionary.getLiveRules(key));
        }
        Set<String> changedKeys = new HashSet<>(newKeys);
        for (Map.Entry<Integer, List<IndexedRule>> entry : changedEntities.entrySet()) {
            newEntityRules.set(entry.getKey(), entry.getValue());
            changedKeys.add(newKeyList.get(entry.getKey()));
        }

        this.entities = updateEntityObjects(newKeys, changedEntities, newKeyList, newIndexes, newEntityRules);
        this.keys = newKeyList;
        this.indexes = newIndexes;
        this.entityRules = newEntityRules;
        sortKeys();

        // The verdicts depending on a new or changed entity are the ones of the entity and of the entities below it,
        // which includes the entities whose parent is a new container.
        EntityChanges changes = new EntityChanges(this.generation.getNumber() + 1,
            this.renumbered ? null : changedKeys, this.generation.getChanges());
        changes.truncate(MAX_REMEMBERED_CHANGES);
        this.generation =
            new RightsGeneration(this.entities, this.indexes, this.sortedKeys, this.sortedIndexes, changes);
        this.renumbered = false;
    }

    /**
     * @return a copy of the entities, with the new and changed ones, and the new parents
     */
    private List<RightsEntity> updateEntityObjects(Set<String> newKeys,
        Map<Integer, List<IndexedRule>> changedEntities, List<String> newKeyList, Map<String, Integer> newIndexes,
        List<List<IndexedRule>> newEntityRules)
    {
        // A new wiki or space can become the parent of existing entities, so compute all the parents again in that
        // case. Otherwise, only the new and changed entities are created.
        boolean newContainer = newKeys.stream().anyMatch(key -> EntityKeys.getKind(key) != EntityKeys.Kind.DOCUMENT);
        List<RightsEntity> newEntities = new ArrayList<>(this.entities);
        for (int index = 0; index < newKeyList.size(); index++) {
            boolean isNew = index >= this.entities.size();
            String key = newKeyList.get(index);
            if (isNew || changedEntities.containsKey(index)) {
                RightsEntity entity = createEntity(key, newEntityRules.get(index), newIndexes);
                if (isNew) {
                    newEntities.add(entity);
                } else {
                    newEntities.set(index, entity);
                }
            } else if (newContainer) {
                RightsEntity entity = newEntities.get(index);
                int parent = getParent(key, newIndexes);
                if (parent != entity.getParent()) {
                    newEntities.set(index, new RightsEntity(key, entity.getRules(), entity.isOpaque(), parent));
                }
            }
        }
        return newEntities;
    }

    private static RightsEntity createEntity(String key, List<IndexedRule> rules, Map<String, Integer> indexes)
    {
        List<EntityRule> entityRules = new ArrayList<>(rules.size());
        boolean opaque = false;
        for (IndexedRule rule : rules) {
            if (rule.getRule() == null) {
                opaque = true;
            } else {
                entityRules.add(rule.getRule());
            }
        }

        return new RightsEntity(key, List.copyOf(entityRules), opaque, getParent(key, indexes));
    }

    private static int getParent(String key, Map<String, Integer> indexes)
    {
        for (String ancestorKey : EntityKeys.getAncestorKeys(key)) {
            Integer index = indexes.get(ancestorKey);
            if (index != null) {
                return index;
            }
        }

        return -1;
    }
    private void sortKeys()
    {
        Integer[] order = new Integer[this.keys.size()];
        BytesRef[] bytes = new BytesRef[order.length];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
            bytes[i] = new BytesRef(this.keys.get(i));
        }
        Arrays.sort(order, (a, b) -> bytes[a].compareTo(bytes[b]));

        this.sortedKeys = new BytesRef[order.length];
        this.sortedIndexes = new int[order.length];
        this.sortedContainers = new boolean[order.length];
        for (int i = 0; i < order.length; i++) {
            this.sortedKeys[i] = bytes[order[i]];
            this.sortedIndexes[i] = order[i];
            this.sortedContainers[i] = this.entities.get(order[i]).getKind() != EntityKeys.Kind.DOCUMENT;
        }
    }

    /**
     * Map each term to the lowest entity declaring rights for it, by walking the sorted terms and the sorted entity
     * keys together: the entity of a term is the entity with the same key, or else the longest wiki or space key that
     * is a prefix of the term. The keys being escaped, a wiki or space key that is a prefix of a term is always the key
     * of an ancestor of the term.
     */
    private int[] buildOrdToEntity(SortedDocValues docRefs) throws IOException
    {
        int[] ordToEntity = new int[docRefs.getValueCount()];
        // The positions in the sorted keys of the wikis and spaces containing the current term, the deepest last.
        int[] containers = new int[16];
        int depth = 0;
        int position = 0;
        TermsEnum terms = docRefs.termsEnum();
        int ord = 0;
        for (BytesRef term = terms.next(); term != null; term = terms.next()) {
            int exact = -1;
            while (position < this.sortedKeys.length && this.sortedKeys[position].compareTo(term) <= 0) {
                BytesRef key = this.sortedKeys[position];
                if (this.sortedContainers[position]) {
                    depth = popUntilPrefixOf(key, containers, depth);
                    if (depth == containers.length) {
                        containers = Arrays.copyOf(containers, depth * 2);
                    }
                    containers[depth++] = position;
                } else if (key.bytesEquals(term)) {
                    exact = position;
                }
                position++;
            }
            depth = popUntilPrefixOf(term, containers, depth);
            if (exact >= 0) {
                ordToEntity[ord] = this.sortedIndexes[exact];
            } else {
                ordToEntity[ord] = depth > 0 ? this.sortedIndexes[containers[depth - 1]] : -1;
            }
            ord++;
        }

        return ordToEntity;
    }

    private int popUntilPrefixOf(BytesRef value, int[] containers, int depth)
    {
        int newDepth = depth;
        while (newDepth > 0 && !StringHelper.startsWith(value, this.sortedKeys[containers[newDepth - 1]])) {
            newDepth--;
        }
        return newDepth;
    }

    /**
     * Point the terms of the added entities to them, where they are deeper than the current entity of the term.
     *
     * @return the patched copy of the array, or the array itself if no term changed
     */
    private int[] patchOrdToEntity(int[] ordToEntity, SortedDocValues docRefs, List<Integer> addedEntities)
        throws IOException
    {
        int[] patched = ordToEntity;
        TermsEnum terms = docRefs.termsEnum();
        for (int entity : addedEntities) {
            BytesRef prefix = new BytesRef(this.keys.get(entity));
            if (this.entities.get(entity).getKind() == EntityKeys.Kind.DOCUMENT) {
                if (terms.seekExact(prefix)) {
                    patched = repoint(patched, ordToEntity, (int) terms.ord(), entity);
                }
            } else if (terms.seekCeil(prefix) != TermsEnum.SeekStatus.END) {
                for (BytesRef term = terms.term(); term != null && StringHelper.startsWith(term, prefix);
                    term = terms.next())
                {
                    patched = repoint(patched, ordToEntity, (int) terms.ord(), entity);
                }
            }
        }

        return patched;
    }

    private int[] repoint(int[] patched, int[] original, int ord, int entity)
    {
        int current = patched[ord];
        // Both keys are prefixes of the term (or equal to it): the longest is the deepest entity.
        if (current >= 0 && this.keys.get(current).length() >= this.keys.get(entity).length()) {
            return patched;
        }

        // The array is shared with the views of the previous searchers: change a copy.
        int[] result = patched == original ? original.clone() : patched;
        result[ord] = entity;
        return result;
    }
}

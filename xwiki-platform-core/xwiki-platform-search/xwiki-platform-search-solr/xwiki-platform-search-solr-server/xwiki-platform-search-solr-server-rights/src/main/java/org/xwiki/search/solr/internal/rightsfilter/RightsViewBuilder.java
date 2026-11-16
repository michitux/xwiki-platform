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
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;
import org.xwiki.security.authorization.SecurityRule;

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
 * <li>the keys of the entities, their indexes and their rules are private to the builder and updated in place, the new
 * keys being merged into the sorted keys; only the list of the entities, which the views use, is copied;</li>
 * <li>the ordinal arrays of new segments are built by a merge-join of the sorted terms with the sorted entity keys;
 * </li>
 * <li>each new generation records the indexes of the entities whose verdicts may have changed ({@link EntityChanges}),
 * so that the verdicts of the requesters are updated instead of computed again ({@link RightsVerdicts}).</li>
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

    /**
     * Compact the entity indexes when more than this ratio of the entities lost their rules, and more than
     * {@link #MIN_COMPACTED_TOMBSTONES}.
     */
    private static final double MAX_TOMBSTONE_RATIO = 0.25;

    private static final int MIN_COMPACTED_TOMBSTONES = 1000;

    /**
     * The number of verdicts to clear that are remembered to update verdicts of older generations, which bounds the
     * work of an update: older verdicts are computed again.
     */
    private static final int MAX_REMEMBERED_CHANGES = 100_000;

    private final RightsVerdicts verdicts;

    /** The data of the segments of the last searcher, by core cache key. */
    private Map<Object, SegmentState> segments = new HashMap<>();

    /** Volatile since queries look up the subjects of the rules (see {@link #findSubject(String)}). */
    private volatile RuleDictionary dictionary = new RuleDictionary();

    /** The key of each entity, by index. */
    private List<String> keys = new ArrayList<>();

    /** The index of each entity, by key. */
    private Map<String, Integer> indexes = new HashMap<>();

    /** The index of each wiki, by key. */
    private Map<String, Integer> wikiIndexes = new HashMap<>();

    /** The live rules of each entity, in evaluation order, by index. */
    private List<List<IndexedRule>> entityRules = new ArrayList<>();

    /** The number of entities that aren't wikis and don't declare rules anymore. */
    private int tombstones;

    /** The entities, replaced (not modified) when they change, as the views of the previous searchers use them. */
    private List<RightsEntity> entities = new ArrayList<>();

    /** The entity keys in byte order, with the index of each and whether it's a wiki or a space. */
    private BytesRef[] sortedKeys = new BytesRef[0];

    private int[] sortedIndexes = new int[0];

    private boolean[] sortedContainers = new boolean[0];

    private RightsGeneration generation =
        new RightsGeneration(List.of(), Map.of(), new EntityChanges(0, null, null));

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
            resetEntities();
            throw e;
        }
    }

    private void resetEntities()
    {
        this.keys = new ArrayList<>();
        this.indexes = new HashMap<>();
        this.wikiIndexes = new HashMap<>();
        this.entityRules = new ArrayList<>();
        this.tombstones = 0;
        this.entities = new ArrayList<>();
        this.sortedKeys = new BytesRef[0];
        this.sortedIndexes = new int[0];
        this.sortedContainers = new boolean[0];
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
                if (!rules.isEmpty() && EntityKeys.isValid(key)) {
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
        int count = countTombstones(changedEntities);
        return count > MIN_COMPACTED_TOMBSTONES && count > MAX_TOMBSTONE_RATIO * this.keys.size();
    }

    /**
     * @return the number of tombstones once the given changes are applied
     */
    private int countTombstones(Map<Integer, List<IndexedRule>> changedEntities)
    {
        int count = this.tombstones;
        for (Map.Entry<Integer, List<IndexedRule>> entry : changedEntities.entrySet()) {
            if (!EntityKeys.isWiki(this.keys.get(entry.getKey()))) {
                boolean wasEmpty = this.entityRules.get(entry.getKey()).isEmpty();
                if (wasEmpty != entry.getValue().isEmpty()) {
                    count += wasEmpty ? -1 : 1;
                }
            }
        }
        return count;
    }

    private void applyChanges(Set<String> newKeys, Map<Integer, List<IndexedRule>> changedEntities)
    {
        boolean renumbering = this.renumbered;
        int firstNew = this.keys.size();
        this.tombstones = countTombstones(changedEntities);
        for (String key : newKeys) {
            int index = this.keys.size();
            this.indexes.put(key, index);
            this.keys.add(key);
            this.entityRules.add(this.dictionary.getLiveRules(key));
            if (EntityKeys.isWiki(key)) {
                this.wikiIndexes.put(key, index);
            }
        }
        for (Map.Entry<Integer, List<IndexedRule>> entry : changedEntities.entrySet()) {
            this.entityRules.set(entry.getKey(), entry.getValue());
        }
        mergeSortedKeys(firstNew);
        this.entities = updateEntityObjects(firstNew, changedEntities.keySet(), renumbering);

        EntityChanges changes = renumbering ? new EntityChanges(this.generation.getNumber() + 1, null,
            this.generation.getChanges()) : recordChanges(firstNew, changedEntities.keySet());
        changes.truncate(MAX_REMEMBERED_CHANGES);
        this.generation = new RightsGeneration(this.entities, Map.copyOf(this.wikiIndexes), changes);
        this.renumbered = false;
    }

    /**
     * @return a copy of the entities with the new and changed ones, and the new parents of the existing entities below
     *     the new wikis and spaces
     */
    private List<RightsEntity> updateEntityObjects(int firstNew, Set<Integer> changedEntities, boolean renumbering)
    {
        List<RightsEntity> newEntities = new ArrayList<>(this.keys.size());
        newEntities.addAll(this.entities);
        for (int index = firstNew; index < this.keys.size(); index++) {
            newEntities.add(createEntity(index));
        }
        for (int index : changedEntities) {
            newEntities.set(index, createEntity(index));
        }
        if (!renumbering) {
            for (int index = firstNew; index < this.keys.size(); index++) {
                if (!EntityKeys.isDocument(this.keys.get(index))) {
                    updateParents(index, firstNew, newEntities);
                }
            }
        }
        return newEntities;
    }

    private void updateParents(int container, int firstNew, List<RightsEntity> newEntities)
    {
        int position = getSortedPosition(container);
        int end = getSubtreeEnd(position);
        for (int i = position + 1; i < end; i++) {
            int index = this.sortedIndexes[i];
            // The new entities were created with their parent.
            if (index < firstNew) {
                RightsEntity entity = newEntities.get(index);
                int parent = getParent(entity.getKey());
                if (parent != entity.getParent()) {
                    newEntities.set(index, new RightsEntity(entity.getKey(), entity.getRules(), entity.isOpaque(),
                        parent));
                }
            }
        }
    }

    /**
     * Record the verdicts that depend on the new and changed entities: the verdicts of the changed entities and of the
     * existing entities below the changed and new wikis and spaces, which include the entities whose parent is a new
     * wiki or space. The new entities themselves have no verdicts yet. The rules of the main wiki apply to all the
     * entities, so changing them clears all the verdicts.
     */
    private EntityChanges recordChanges(int firstNew, Set<Integer> changedEntities)
    {
        long number = this.generation.getNumber() + 1;
        FixedBitSet cleared = new FixedBitSet(firstNew);
        List<Integer> roots = new ArrayList<>(changedEntities);
        for (int index = firstNew; index < this.keys.size(); index++) {
            roots.add(index);
        }
        for (int index : roots) {
            String key = this.keys.get(index);
            if (EntityKeys.MAIN_WIKI_KEY.equals(key)) {
                return new EntityChanges(number, null, this.generation.getChanges());
            }
            if (EntityKeys.isDocument(key)) {
                if (index < firstNew) {
                    cleared.set(index);
                }
            } else {
                int position = getSortedPosition(index);
                int end = getSubtreeEnd(position);
                for (int i = position; i < end; i++) {
                    if (this.sortedIndexes[i] < firstNew) {
                        cleared.set(this.sortedIndexes[i]);
                    }
                }
            }
        }

        int[] clearedIndexes = new int[cleared.cardinality()];
        int count = 0;
        for (int index = 0; index < firstNew; index++) {
            if (cleared.get(index)) {
                clearedIndexes[count++] = index;
            }
        }
        return new EntityChanges(number, clearedIndexes, this.generation.getChanges());
    }

    private RightsEntity createEntity(int index)
    {
        String key = this.keys.get(index);
        List<IndexedRule> rules = this.entityRules.get(index);
        List<SecurityRule> rulesOfEntity = new ArrayList<>(rules.size());
        boolean opaque = false;
        for (IndexedRule rule : rules) {
            if (rule.getRule() == null) {
                opaque = true;
            } else {
                rulesOfEntity.add(rule.getRule());
            }
        }

        return new RightsEntity(key, List.copyOf(rulesOfEntity), opaque, getParent(key));
    }

    private int getParent(String key)
    {
        for (String ancestorKey : EntityKeys.getAncestorKeys(key)) {
            Integer index = this.indexes.get(ancestorKey);
            if (index != null) {
                return index;
            }
        }

        return -1;
    }

    /**
     * @return the position of the key of an entity in the sorted keys
     */
    private int getSortedPosition(int index)
    {
        return Arrays.binarySearch(this.sortedKeys, new BytesRef(this.keys.get(index)));
    }

    /**
     * @return the position after the last key starting with the key at the given position, which are the keys of the
     *     entities below it for a wiki or a space, as the keys are escaped
     */
    private int getSubtreeEnd(int position)
    {
        BytesRef prefix = this.sortedKeys[position];
        int end = position + 1;
        while (end < this.sortedKeys.length && StringHelper.startsWith(this.sortedKeys[end], prefix)) {
            end++;
        }
        return end;
    }

    /**
     * Merge the keys of the entities added from the given index into the sorted keys.
     */
    private void mergeSortedKeys(int firstNew)
    {
        int added = this.keys.size() - firstNew;
        if (added == 0) {
            return;
        }
        Integer[] newIndexes = new Integer[added];
        BytesRef[] newKeys = new BytesRef[this.keys.size()];
        for (int i = 0; i < added; i++) {
            newIndexes[i] = firstNew + i;
            newKeys[firstNew + i] = new BytesRef(this.keys.get(firstNew + i));
        }
        Arrays.sort(newIndexes, (a, b) -> newKeys[a].compareTo(newKeys[b]));

        int length = this.sortedKeys.length + added;
        BytesRef[] mergedKeys = new BytesRef[length];
        int[] mergedIndexes = new int[length];
        boolean[] mergedContainers = new boolean[length];
        int existing = 0;
        int next = 0;
        for (int i = 0; i < length; i++) {
            if (next < added && (existing == this.sortedKeys.length
                || newKeys[newIndexes[next]].compareTo(this.sortedKeys[existing]) < 0))
            {
                int index = newIndexes[next++];
                mergedKeys[i] = newKeys[index];
                mergedIndexes[i] = index;
                mergedContainers[i] = !EntityKeys.isDocument(this.keys.get(index));
            } else {
                mergedKeys[i] = this.sortedKeys[existing];
                mergedIndexes[i] = this.sortedIndexes[existing];
                mergedContainers[i] = this.sortedContainers[existing];
                existing++;
            }
        }
        this.sortedKeys = mergedKeys;
        this.sortedIndexes = mergedIndexes;
        this.sortedContainers = mergedContainers;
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
            if (this.entities.get(entity).isDocument()) {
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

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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.FixedBitSet;
import org.apache.lucene.util.StringHelper;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.security.authorization.SecurityRule;

/**
 * The entities declaring rights and all the wikis, numbered so that a {@link RightsGeneration} and the verdicts of the
 * requesters can refer to them by index, and arranged in a tree: the parent of an entity is the closest entity
 * containing it, and the main wiki is the parent of the other wikis.
 * <p>
 * The tree is updated in place from the live rules of the entities whose rows changed, so that a change only costs
 * what it changes:
 * <ul>
 * <li>the entities keep their index across generations: new ones are appended, while entities without rules anymore
 * are kept as empty tombstones until they're too many and the indexes are compacted;</li>
 * <li>the keys of the entities, their indexes and their rules are private to the tree, the new keys being merged
 * into the sorted keys; only the list of the entities, which the generations use, is copied;</li>
 * <li>each new generation records the indexes of the entities whose verdicts may have changed ({@link EntityChanges}),
 * so that the verdicts of the requesters are updated instead of computed again ({@link RightsVerdicts}).</li>
 * </ul>
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class EntityTree
{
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

    /** The key of each entity, by index. */
    private List<String> keys;

    /** The index of each entity, by key. */
    private Map<String, Integer> indexes;

    /** The index of each wiki, by key. */
    private Map<String, Integer> wikiIndexes;

    /** The live rules of each entity, in evaluation order, by index. */
    private List<List<IndexedRule>> entityRules;

    /** The number of entities that aren't wikis and don't declare rules anymore. */
    private int tombstones;

    /** The entities, replaced (not modified) when they change, as the generations of older searchers use them. */
    private List<RightsEntity> entities;

    /** The entity keys in byte order, with the index of each and whether it's a wiki or a space. */
    private BytesRef[] sortedKeys;

    private int[] sortedIndexes;

    private boolean[] sortedContainers;

    private RightsGeneration generation =
        new RightsGeneration(List.of(), new EntityChanges(0, null, null));

    /** {@code true} when the entities are numbered from scratch, which the verdicts can't be updated over. */
    private boolean renumbered;

    /**
     * The live rules of the entities.
     *
     * @version $Id$
     */
    public interface LiveRules
    {
        /**
         * @param entityKey the key of an entity
         * @return the live rules of the entity, in evaluation order, empty if it has none
         */
        List<IndexedRule> get(String entityKey);

        /**
         * @return the keys of the entities that have live rules
         */
        Collection<String> getEntityKeys();
    }

    /**
     * Maps sorted terms of the {@code docref} field to the lowest entity declaring rights for them, by walking the
     * terms and the sorted entity keys together: the entity of a term is the entity with the same key, or else the
     * longest wiki or space key that is a prefix of the term. The keys being escaped, a wiki or space key that is a
     * prefix of a term is always the key of an ancestor of the term.
     *
     * @version $Id$
     */
    public final class Cursor
    {
        /** The positions in the sorted keys of the wikis and spaces containing the current term, the deepest last. */
        private int[] containers = new int[16];

        private int depth;

        private int position;

        private Cursor()
        {
        }

        /**
         * @param term a term, greater than the terms passed before
         * @return the index of the lowest entity declaring rights for the term, or -1 if there's none
         */
        public int entityOf(BytesRef term)
        {
            int exact = -1;
            while (this.position < sortedKeys.length && sortedKeys[this.position].compareTo(term) <= 0) {
                BytesRef key = sortedKeys[this.position];
                if (sortedContainers[this.position]) {
                    popUntilPrefixOf(key);
                    if (this.depth == this.containers.length) {
                        this.containers = Arrays.copyOf(this.containers, this.depth * 2);
                    }
                    this.containers[this.depth++] = this.position;
                } else if (key.bytesEquals(term)) {
                    exact = this.position;
                }
                this.position++;
            }
            popUntilPrefixOf(term);
            if (exact >= 0) {
                return sortedIndexes[exact];
            }
            return this.depth > 0 ? sortedIndexes[this.containers[this.depth - 1]] : -1;
        }

        private void popUntilPrefixOf(BytesRef value)
        {
            while (this.depth > 0 && !StringHelper.startsWith(value, sortedKeys[this.containers[this.depth - 1]])) {
                this.depth--;
            }
        }
    }

    /**
     * Create an empty tree.
     */
    public EntityTree()
    {
        reset();
    }

    /**
     * Forget all the entities: the next update numbers them from scratch.
     */
    public void reset()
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
    }

    /**
     * @return the generation of the current entities
     */
    public RightsGeneration getGeneration()
    {
        return this.generation;
    }

    /**
     * @return the current entities, by index
     */
    public List<RightsEntity> getEntities()
    {
        return this.entities;
    }

    /**
     * @return a new cursor over the current entities
     */
    public Cursor cursor()
    {
        return new Cursor();
    }

    /**
     * Update the entities whose live rules may have changed, and add the new wikis.
     *
     * @param touchedKeys the keys of the entities whose live rules may have changed
     * @param wikiKeys the keys of all the wikis
     * @param liveRules the live rules of the entities
     * @return the indexes of the entities added without changing the indexes of the existing ones, or {@code null} if
     *     all the entities were numbered again
     */
    public List<Integer> apply(Set<String> touchedKeys, Collection<String> wikiKeys, LiveRules liveRules)
    {
        if (touchedKeys.isEmpty() && this.indexes.keySet().containsAll(wikiKeys)) {
            return List.of();
        }
        Map<Integer, List<IndexedRule>> changedEntities = new HashMap<>();
        Set<String> newKeys = getNewKeys(touchedKeys, wikiKeys, changedEntities, liveRules);
        if (newKeys.isEmpty() && changedEntities.isEmpty()) {
            // Only rows moved (re-indexed with the same rules, merged segments): keep everything.
            return List.of();
        }

        if (needsCompaction(changedEntities)) {
            // Number all the entities again, without the ones that don't declare rules anymore.
            reset();
            changedEntities.clear();
            newKeys = getNewKeys(liveRules.getEntityKeys(), wikiKeys, changedEntities, liveRules);
        }

        List<Integer> addedEntities = null;
        if (!this.renumbered) {
            addedEntities = new ArrayList<>(newKeys.size());
            for (int i = 0; i < newKeys.size(); i++) {
                addedEntities.add(this.keys.size() + i);
            }
        }

        applyChanges(newKeys, changedEntities, liveRules);

        return addedEntities;
    }

    /**
     * Compare the live rules of the touched entities with their current rules.
     *
     * @param changedEntities collects the known entities whose rules changed, with their new rules
     * @return the new wikis and the new entities declaring rules, sorted
     */
    private Set<String> getNewKeys(Collection<String> touchedKeys, Collection<String> wikiKeys,
        Map<Integer, List<IndexedRule>> changedEntities, LiveRules liveRules)
    {
        Set<String> newKeys = new TreeSet<>();
        for (String wikiKey : wikiKeys) {
            if (!this.indexes.containsKey(wikiKey)) {
                newKeys.add(wikiKey);
            }
        }
        for (String key : touchedKeys) {
            List<IndexedRule> rules = liveRules.get(key);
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

    private void applyChanges(Set<String> newKeys, Map<Integer, List<IndexedRule>> changedEntities,
        LiveRules liveRules)
    {
        boolean renumbering = this.renumbered;
        int firstNew = this.keys.size();
        this.tombstones = countTombstones(changedEntities);
        for (String key : newKeys) {
            int index = this.keys.size();
            this.indexes.put(key, index);
            this.keys.add(key);
            this.entityRules.add(liveRules.get(key));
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
        this.generation = new RightsGeneration(this.entities, changes);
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
                String key = this.keys.get(index);
                if (EntityKeys.MAIN_WIKI_KEY.equals(key)) {
                    // The main wiki is the parent of the other wikis, which don't contain its key.
                    for (int wiki : this.wikiIndexes.values()) {
                        updateParent(wiki, firstNew, newEntities);
                    }
                }
                if (!EntityKeys.isDocument(key)) {
                    int position = getSortedPosition(index);
                    int end = getSubtreeEnd(position);
                    for (int i = position + 1; i < end; i++) {
                        updateParent(this.sortedIndexes[i], firstNew, newEntities);
                    }
                }
            }
        }
        return newEntities;
    }

    private void updateParent(int index, int firstNew, List<RightsEntity> newEntities)
    {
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
        if (EntityKeys.isWiki(key) && !EntityKeys.MAIN_WIKI_KEY.equals(key)) {
            Integer mainWiki = this.indexes.get(EntityKeys.MAIN_WIKI_KEY);
            return mainWiki != null ? mainWiki : -1;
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
}

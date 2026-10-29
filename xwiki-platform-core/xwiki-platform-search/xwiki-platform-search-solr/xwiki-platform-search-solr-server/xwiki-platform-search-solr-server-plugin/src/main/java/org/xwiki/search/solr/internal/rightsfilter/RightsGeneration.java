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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.StringHelper;
import org.xwiki.security.settlement.internal.AccessState;
import org.xwiki.security.settlement.internal.DefaultSettlement;
import org.xwiki.security.settlement.internal.LevelType;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.RuleAdapter;
import org.xwiki.security.settlement.internal.SettlementLevel;

/**
 * The entities declaring rights, and their rules, as they are between two changes of the rules: the views of all the
 * searchers following commits that don't change any rule share the same generation. The verdicts of the requesters
 * are computed for a generation, and updated from one generation to the next through its {@link EntityChanges}.
 * <p>
 * A generation also keeps, for each entity, the levels of the hierarchy that the settlement evaluates, which only
 * depend on the entities, the registered rights and the main wiki: they're computed once for all the requesters.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsGeneration
{
    private static final String VIEW_RIGHT = "view";

    /** The levels of an entity whose rules (or the rules of an ancestor) can't be evaluated, which denies view. */
    private static final List<SettlementLevel<EntityRule>> OPAQUE = Collections.unmodifiableList(new ArrayList<>());

    private final List<RightsEntity> entities;

    private final Map<String, Integer> entityIndexes;

    private final BytesRef[] sortedKeys;

    private final int[] sortedIndexes;

    private final EntityChanges changes;

    /** The levels of the entities, by main wiki and registered rights. */
    private final Map<String, Hierarchy> hierarchies = new ConcurrentHashMap<>();

    /**
     * @param entities the entities declaring rights, and all the wikis
     * @param entityIndexes the index of each entity by key
     * @param sortedKeys the keys of the entities in byte order
     * @param sortedIndexes the index of the entity of each sorted key
     * @param changes the changes that led to this generation
     */
    public RightsGeneration(List<RightsEntity> entities, Map<String, Integer> entityIndexes, BytesRef[] sortedKeys,
        int[] sortedIndexes, EntityChanges changes)
    {
        this.entities = entities;
        this.entityIndexes = entityIndexes;
        this.sortedKeys = sortedKeys;
        this.sortedIndexes = sortedIndexes;
        this.changes = changes;
    }

    /**
     * @return the number of the generation, increasing with each change of the rules of a core
     */
    public long getNumber()
    {
        return this.changes.getGeneration();
    }

    /**
     * @return the changes that led to this generation
     */
    public EntityChanges getChanges()
    {
        return this.changes;
    }

    /**
     * @return the entities declaring rights, and all the wikis
     */
    public List<RightsEntity> getEntities()
    {
        return this.entities;
    }

    /**
     * @param key the key of an entity
     * @return the index of the entity, or -1 if it's unknown
     */
    public int getEntityIndex(String key)
    {
        Integer index = this.entityIndexes.get(key);
        return index != null ? index : -1;
    }

    /**
     * Update verdicts computed for an older generation to this one.
     *
     * @param requester the requester of the verdicts
     * @param verdicts the verdicts of the requester
     * @param generation the number of the generation of the verdicts
     * @return the verdicts for this generation, without the ones that may have changed since the given generation, or
     *     {@code null} if they can't be updated
     */
    public byte[] update(RightsRequester requester, byte[] verdicts, long generation)
    {
        Set<String> changedKeys = this.changes.getKeysSince(generation);
        // The rules of the main wiki apply to all the entities.
        if (changedKeys == null || changedKeys.contains(requester.getMainWikiKey())) {
            return null;
        }

        byte[] updated = Arrays.copyOf(verdicts, this.entities.size());
        for (String key : changedKeys) {
            clearDependents(updated, key);
        }
        return updated;
    }

    /**
     * Forget the verdicts that depend on the rules of an entity: the verdict of the entity, and of the entities below
     * it. The keys being escaped, the keys of the entities below a wiki or a space are the keys starting with its key,
     * which follow it in byte order.
     */
    private void clearDependents(byte[] verdicts, String key)
    {
        BytesRef prefix = new BytesRef(key);
        int position = Arrays.binarySearch(this.sortedKeys, prefix);
        if (EntityKeys.getKind(key) == EntityKeys.Kind.DOCUMENT) {
            if (position >= 0) {
                verdicts[this.sortedIndexes[position]] = RightsView.UNKNOWN;
            }
        } else {
            for (int i = position >= 0 ? position : -position - 1;
                i < this.sortedKeys.length && StringHelper.startsWith(this.sortedKeys[i], prefix); i++)
            {
                verdicts[this.sortedIndexes[i]] = RightsView.UNKNOWN;
            }
        }
    }

    /**
     * @param requester the user for whom a query is filtered
     * @param entityIndex the index of an entity
     * @return {@code true} if the requester may view the entity
     */
    public boolean isViewAllowed(RightsRequester requester, int entityIndex)
    {
        Hierarchy hierarchy = this.hierarchies.get(requester.getSettlementKey());
        if (hierarchy == null) {
            hierarchy = this.hierarchies.computeIfAbsent(requester.getSettlementKey(), key -> new Hierarchy(requester));
        }

        return hierarchy.isViewAllowed(requester, entityIndex);
    }

    /**
     * The levels of each entity for the requesters with the same main wiki and registered rights, computed on first
     * use: the level of the entity followed by the levels of its parent.
     */
    private final class Hierarchy
    {
        private final RightTable rights;

        private final int view;

        private final String mainWikiKey;

        private final int mainWiki;

        private final DefaultSettlement<EntityRule, String, String> settlement;

        /**
         * The levels of each entity, filled lazily. Concurrent queries compute and write equal immutable lists.
         */
        private final List<SettlementLevel<EntityRule>>[] levels;

        @SuppressWarnings("unchecked")
        Hierarchy(RightsRequester requester)
        {
            this.rights = requester.getRights();
            this.view = this.rights.indexOf(VIEW_RIGHT);
            this.mainWikiKey = requester.getMainWikiKey();
            this.mainWiki = getEntityIndex(this.mainWikiKey);
            this.settlement = new DefaultSettlement<>(new Adapter(this.rights));
            this.levels = new List[getEntities().size()];
        }

        boolean isViewAllowed(RightsRequester requester, int entityIndex)
        {
            if (this.view < 0) {
                return false;
            }

            List<SettlementLevel<EntityRule>> entityLevels = getLevels(entityIndex);
            if (entityLevels == OPAQUE) {
                return false;
            }

            return this.settlement.settle(this.rights, requester.getUser(), requester.getUserGroups(), entityLevels,
                requester.isDenyUndetermined(getEntities().get(entityIndex).getWikiKey())).get(this.view)
                == AccessState.ALLOW;
        }

        private List<SettlementLevel<EntityRule>> getLevels(int entityIndex)
        {
            List<SettlementLevel<EntityRule>> entityLevels = this.levels[entityIndex];
            if (entityLevels == null) {
                entityLevels = computeLevels(entityIndex);
                this.levels[entityIndex] = entityLevels;
            }
            return entityLevels;
        }

        /**
         * @return the levels of the hierarchy of the entity that declare rights, the most specific first, then the
         *     main wiki
         */
        private List<SettlementLevel<EntityRule>> computeLevels(int entityIndex)
        {
            RightsEntity entity = getEntities().get(entityIndex);
            if (entity.isOpaque()) {
                return OPAQUE;
            }

            List<SettlementLevel<EntityRule>> parentLevels;
            if (entity.getParent() >= 0) {
                parentLevels = getLevels(entity.getParent());
            } else if (this.mainWiki >= 0 && !entity.getKey().equals(this.mainWikiKey)) {
                // A wiki other than the main wiki: the main wiki follows.
                parentLevels = getLevels(this.mainWiki);
            } else {
                parentLevels = List.of();
            }
            if (parentLevels == OPAQUE || entity.getRules().isEmpty()) {
                return parentLevels;
            }

            List<SettlementLevel<EntityRule>> entityLevels = new ArrayList<>(parentLevels.size() + 1);
            entityLevels.add(new SettlementLevel<>(this.rights.getEnabledRights(getLevelType(entity)),
                entity.getRules()));
            entityLevels.addAll(parentLevels);
            return List.copyOf(entityLevels);
        }

        private LevelType getLevelType(RightsEntity entity)
        {
            switch (entity.getKind()) {
                case WIKI:
                    return entity.getKey().equals(this.mainWikiKey) ? LevelType.MAIN_WIKI : LevelType.WIKI;
                case SPACE:
                    return LevelType.SPACE;
                default:
                    return LevelType.DOCUMENT;
            }
        }
    }

    /**
     * Lets the settlement evaluate {@link EntityRule}s against the rights of a request.
     */
    private static final class Adapter implements RuleAdapter<EntityRule, String, String>
    {
        private final RightTable rights;

        Adapter(RightTable rights)
        {
            this.rights = rights;
        }

        @Override
        public AccessState getState(EntityRule rule)
        {
            return rule.getState();
        }

        @Override
        public boolean matchRight(EntityRule rule, int right)
        {
            return rule.matchRight(this.rights.getName(right));
        }

        @Override
        public boolean matchUser(EntityRule rule, String user)
        {
            return rule.matchUser(user);
        }

        @Override
        public boolean matchGroup(EntityRule rule, String group)
        {
            return rule.matchGroup(group);
        }

        @Override
        public Collection<?> getGroupKeys(EntityRule rule)
        {
            return rule.getGroups();
        }
    }
}

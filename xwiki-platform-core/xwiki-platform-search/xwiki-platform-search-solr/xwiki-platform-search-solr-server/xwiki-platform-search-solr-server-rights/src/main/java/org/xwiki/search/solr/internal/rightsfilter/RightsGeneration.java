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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.SettlementLevel;

/**
 * The entities declaring rights, and their rules, as they are between two changes of the rules: the views of all the
 * searchers following commits that don't change any rule share the same generation. The verdicts of the requesters
 * are computed for a generation, and updated from one generation to the next through its {@link EntityChanges}.
 * <p>
 * A generation also keeps, for each entity, the levels of the hierarchy that the settlement evaluates, which only
 * depend on the entities and the rights of the requester: they're computed once for all the requesters.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsGeneration
{
    /** The levels of an entity whose rules (or the rules of an ancestor) can't be evaluated, which denies view. */
    private static final List<SettlementLevel> OPAQUE = Collections.unmodifiableList(new ArrayList<>());

    private final List<RightsEntity> entities;

    private final Map<String, Integer> wikiIndexes;

    private final EntityChanges changes;

    /** The levels of the entities, by main wiki and registered rights. */
    private final Map<String, Hierarchy> hierarchies = new ConcurrentHashMap<>();

    /**
     * @param entities the entities declaring rights, and all the wikis
     * @param wikiIndexes the index of each wiki by key
     * @param changes the changes that led to this generation
     */
    public RightsGeneration(List<RightsEntity> entities, Map<String, Integer> wikiIndexes, EntityChanges changes)
    {
        this.entities = entities;
        this.wikiIndexes = wikiIndexes;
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
     * @param wikiKey the key of a wiki
     * @return the index of the wiki, or -1 if it's unknown
     */
    public int getWikiIndex(String wikiKey)
    {
        Integer index = this.wikiIndexes.get(wikiKey);
        return index != null ? index : -1;
    }

    /**
     * Update verdicts computed for an older generation to this one.
     *
     * @param verdicts the verdicts of a requester
     * @param generation the number of the generation of the verdicts
     * @return the verdicts for this generation, without the ones that may have changed since the given generation, or
     *     {@code null} if they can't be updated
     */
    public int[] update(int[] verdicts, long generation)
    {
        return this.changes.update(verdicts, generation, this.entities.size());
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
     * The levels of each entity for the requesters with the same rights and settlement, computed on first use: the
     * level of the entity followed by the levels of its parent.
     */
    private final class Hierarchy
    {
        private final RightTable rights;

        private final int mainWiki;

        /**
         * The levels of each entity, filled lazily. Concurrent queries compute and write equal immutable lists.
         */
        private final List<SettlementLevel>[] levels;

        @SuppressWarnings("unchecked")
        Hierarchy(RightsRequester requester)
        {
            this.rights = requester.getRights();
            this.mainWiki = getWikiIndex(EntityKeys.MAIN_WIKI_KEY);
            this.levels = new List[getEntities().size()];
        }

        boolean isViewAllowed(RightsRequester requester, int entityIndex)
        {
            if (requester.getView() < 0) {
                return false;
            }
            List<SettlementLevel> entityLevels = getLevels(entityIndex);
            if (entityLevels == OPAQUE) {
                return false;
            }
            return requester.getSettlement().settle(this.rights, requester.getUser(), requester.getGroups(),
                entityLevels, requester.isDenyUndetermined(getEntities().get(entityIndex)))
                .get(requester.getView()) == RuleState.ALLOW;
        }

        private List<SettlementLevel> getLevels(int entityIndex)
        {
            List<SettlementLevel> entityLevels = this.levels[entityIndex];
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
        private List<SettlementLevel> computeLevels(int entityIndex)
        {
            RightsEntity entity = getEntities().get(entityIndex);
            if (entity.isOpaque()) {
                return OPAQUE;
            }
            List<SettlementLevel> parentLevels;
            if (entity.getParent() >= 0) {
                parentLevels = getLevels(entity.getParent());
            } else if (this.mainWiki >= 0 && entityIndex != this.mainWiki) {
                // A wiki other than the main wiki: the main wiki follows.
                parentLevels = getLevels(this.mainWiki);
            } else {
                parentLevels = List.of();
            }
            if (parentLevels == OPAQUE || entity.getRules().isEmpty()) {
                return parentLevels;
            }
            List<SettlementLevel> entityLevels = new ArrayList<>(parentLevels.size() + 1);
            entityLevels.add(
                new SettlementLevel(this.rights.getEnabledRights(entity.getLevelType()), entity.getRules()));
            entityLevels.addAll(parentLevels);
            return List.copyOf(entityLevels);
        }
    }
}

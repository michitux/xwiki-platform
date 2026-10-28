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
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.xwiki.security.settlement.internal.AccessState;
import org.xwiki.security.settlement.internal.DefaultSettlement;
import org.xwiki.security.settlement.internal.LevelType;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.RuleAdapter;
import org.xwiki.security.settlement.internal.SettlementLevel;

/**
 * The rights data of one searcher: the entities declaring rights, the mapping from the {@code docref} ordinals of each
 * segment of the searcher to the lowest entity declaring rights for the document, and the verdicts already computed
 * for each requester. A query uses only the view of its own searcher, so that it never mixes data from different
 * states of the index.
 * <p>
 * The {@link RightsViewBuilder} of the core shares the unchanged parts between the views of consecutive searchers: the
 * entities, the arrays of the segments, and the verdicts as long as no rule changed.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsView
{
    /** The verdict of an entity whose view right hasn't been settled yet. */
    public static final byte UNKNOWN = 0;

    /** The verdict of an entity where the view right is allowed. */
    public static final byte ALLOW = 1;

    /** The verdict of an entity where the view right is denied. */
    public static final byte DENY = 2;

    private static final String VIEW_RIGHT = "view";

    private final List<RightsEntity> entities;

    private final Map<String, Integer> entityIndexes;

    private final int[][] ordToEntity;

    private final RightsVerdicts verdicts;

    /**
     * @param entities the entities declaring rights, and all the wikis
     * @param entityIndexes the index of each entity by key
     * @param ordToEntity for each segment (by its ordinal in the searcher), the index of the lowest entity declaring
     *     rights for each {@code docref} ordinal
     * @param verdicts the verdicts computed for the entities
     */
    public RightsView(List<RightsEntity> entities, Map<String, Integer> entityIndexes, int[][] ordToEntity,
        RightsVerdicts verdicts)
    {
        this.entities = entities;
        this.entityIndexes = entityIndexes;
        this.ordToEntity = ordToEntity;
        this.verdicts = verdicts;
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
     * @param segment the ordinal of the segment in the searcher
     * @return the index of the lowest entity declaring rights for each {@code docref} ordinal of the segment, or
     *     {@code null} if the segment is unknown
     */
    public int[] getOrdToEntity(int segment)
    {
        return segment < this.ordToEntity.length ? this.ordToEntity[segment] : null;
    }

    /**
     * @param requester the user for whom a query is filtered
     * @return the verdicts of the requester, indexed by entity, filled lazily by {@link #settle(RightsRequester, byte[],
     *     int)}
     */
    public byte[] getVerdicts(RightsRequester requester)
    {
        return this.verdicts.get(requester);
    }

    /**
     * @return the verdicts computed for the entities, shared with the views having the same entities and rules
     */
    public RightsVerdicts getVerdictStore()
    {
        return this.verdicts;
    }

    /**
     * Settle the view right of the requester on an entity, and remember it in its verdicts. Concurrent settlements of
     * the same entity compute and write the same value.
     *
     * @param requester the user for whom a query is filtered
     * @param verdicts the verdicts of the requester
     * @param entity the index of the entity
     * @return the verdict, {@link #ALLOW} or {@link #DENY}
     */
    public byte settle(RightsRequester requester, byte[] verdicts, int entity)
    {
        byte verdict = settle(requester, entity) ? ALLOW : DENY;
        verdicts[entity] = verdict;
        return verdict;
    }

    private boolean settle(RightsRequester requester, int entityIndex)
    {
        RightTable rights = requester.getRights();
        int view = rights.indexOf(VIEW_RIGHT);
        if (view < 0) {
            return false;
        }

        // The levels of the hierarchy that declare rights, the most specific first, then the main wiki.
        List<SettlementLevel<EntityRule>> levels = new ArrayList<>();
        RightsEntity entity = this.entities.get(entityIndex);
        String wikiKey = entity.getWikiKey();
        for (int index = entityIndex; index >= 0; index = this.entities.get(index).getParent()) {
            if (!addLevel(this.entities.get(index), requester, levels)) {
                return false;
            }
        }
        int mainWiki = getEntityIndex(requester.getMainWikiKey());
        if (!wikiKey.equals(requester.getMainWikiKey()) && mainWiki >= 0
            && !addLevel(this.entities.get(mainWiki), requester, levels))
        {
            return false;
        }

        DefaultSettlement<EntityRule, String, String> settlement = new DefaultSettlement<>(new Adapter(rights));

        return settlement.settle(rights, requester.getUser(), requester.getUserGroups(), levels,
            requester.isDenyUndetermined(wikiKey)).get(view) == AccessState.ALLOW;
    }

    /**
     * @return {@code false} if the entity has rules that can't be evaluated, which denies the view right
     */
    private boolean addLevel(RightsEntity entity, RightsRequester requester, List<SettlementLevel<EntityRule>> levels)
    {
        if (entity.isOpaque()) {
            return false;
        }

        levels.add(new SettlementLevel<>(requester.getRights().getEnabledRights(getLevelType(entity, requester)),
            entity.getRules()));

        return true;
    }

    private LevelType getLevelType(RightsEntity entity, RightsRequester requester)
    {
        switch (entity.getKind()) {
            case WIKI:
                return entity.getKey().equals(requester.getMainWikiKey()) ? LevelType.MAIN_WIKI : LevelType.WIKI;
            case SPACE:
                return LevelType.SPACE;
            default:
                return LevelType.DOCUMENT;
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

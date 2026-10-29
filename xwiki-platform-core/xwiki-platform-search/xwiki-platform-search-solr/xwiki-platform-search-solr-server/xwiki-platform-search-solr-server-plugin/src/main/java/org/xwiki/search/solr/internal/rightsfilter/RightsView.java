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

import java.util.List;

/**
 * The rights data of one searcher: the mapping from the {@code docref} ordinals of each segment of the searcher to the
 * lowest entity declaring rights for the document, and the {@link RightsGeneration} of the entities with the verdicts
 * computed for it. A query uses only the view of its own searcher, so that it never mixes data from different states of
 * the index.
 * <p>
 * The {@link RightsViewBuilder} of the core shares the unchanged parts between the views of consecutive searchers: the
 * generation as long as no rule changed, and the arrays of the unchanged segments.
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

    private final RightsGeneration generation;

    private final int[][] ordToEntity;

    private final RightsVerdicts verdicts;

    /**
     * @param generation the entities declaring rights
     * @param ordToEntity for each segment (by its ordinal in the searcher), the index of the lowest entity declaring
     *     rights for each {@code docref} ordinal
     * @param verdicts the verdicts computed for the requesters in the core
     */
    public RightsView(RightsGeneration generation, int[][] ordToEntity, RightsVerdicts verdicts)
    {
        this.generation = generation;
        this.ordToEntity = ordToEntity;
        this.verdicts = verdicts;
    }

    /**
     * @return the generation of the entities of the view
     */
    public RightsGeneration getGeneration()
    {
        return this.generation;
    }

    /**
     * @return the entities declaring rights, and all the wikis
     */
    public List<RightsEntity> getEntities()
    {
        return this.generation.getEntities();
    }

    /**
     * @param key the key of an entity
     * @return the index of the entity, or -1 if it's unknown
     */
    public int getEntityIndex(String key)
    {
        return this.generation.getEntityIndex(key);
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
        return this.verdicts.get(requester, this.generation);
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
        byte verdict = this.generation.isViewAllowed(requester, entity) ? ALLOW : DENY;
        verdicts[entity] = verdict;
        return verdict;
    }
}

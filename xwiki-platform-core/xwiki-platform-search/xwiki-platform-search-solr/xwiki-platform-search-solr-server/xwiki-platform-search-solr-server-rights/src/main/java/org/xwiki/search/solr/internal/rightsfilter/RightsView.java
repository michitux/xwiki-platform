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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The rights data of one searcher: the mapping from the {@code docref} ordinals of each segment of the searcher to the
 * lowest entity declaring rights for the document, and the {@link RightsGeneration} of the entities with the verdicts
 * computed for it. A query uses only the view of its own searcher, so that it never mixes data from different states of
 * the index.
 * <p>
 * A query asks {@link #forRequester(RightsRequester)} for the visibility of the rows of each segment: the view of the
 * entity of a row is settled once per requester and entity, and cached for the following queries of the requester.
 * <p>
 * The {@link RightsViewBuilder} of the core shares the unchanged parts between the views of consecutive searchers: the
 * generation as long as no rule changed, and the arrays of the unchanged segments.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsView
{
    private static final Logger LOGGER = LoggerFactory.getLogger(RightsView.class);

    private final RightsGeneration generation;

    private final int[][] ordToEntity;

    private final RightsVerdicts verdicts;

    /**
     * The visibility of the rows for one requester.
     *
     * @version $Id$
     */
    public final class Requester
    {
        private final RightsRequester requester;

        private final RightsGeneration requesterGeneration;

        private final int[] verdicts;

        private Requester(RightsRequester requester)
        {
            this.requester = requester;
            this.requesterGeneration = generation;
            this.verdicts = getVerdicts(requester);
        }

        /**
         * @param segment the ordinal of the segment in the searcher
         * @param valueCount the number of {@code docref} values of the segment
         * @return the visibility of the rows of the segment, hiding all of them if the segment doesn't match the view
         */
        public Segment segment(int segment, int valueCount)
        {
            int[] segmentOrdToEntity = getOrdToEntity(segment);
            if (segmentOrdToEntity == null || segmentOrdToEntity.length != valueCount) {
                LOGGER.warn("The rights don't match segment [{}], hiding its documents", segment);
                segmentOrdToEntity = null;
            }
            return new Segment(this, segmentOrdToEntity);
        }

        /**
         * @param entity the index of an entity of the view
         * @return {@code true} if the requester may view what the entity governs
         */
        boolean isVisible(int entity)
        {
            byte verdict = VerdictArrays.get(this.verdicts, entity);
            if (verdict == VerdictArrays.UNKNOWN) {
                // Concurrent settlements of the same entity compute and write the same value.
                verdict = this.requesterGeneration.isViewAllowed(this.requester, entity) ? VerdictArrays.ALLOW
                    : VerdictArrays.DENY;
                VerdictArrays.set(this.verdicts, entity, verdict);
            }
            return verdict == VerdictArrays.ALLOW;
        }
    }

    /**
     * The visibility of the rows of one segment for one requester.
     *
     * @version $Id$
     */
    public static final class Segment
    {
        private final Requester requester;

        private final int[] ordToEntity;

        private Segment(Requester requester, int[] ordToEntity)
        {
            this.requester = requester;
            this.ordToEntity = ordToEntity;
        }

        /**
         * @param docRefOrd the ordinal of the {@code docref} value of a row in the segment
         * @return {@code true} if the requester may view the row
         */
        public boolean isVisible(int docRefOrd)
        {
            if (this.ordToEntity == null) {
                return false;
            }
            int entity = this.ordToEntity[docRefOrd];
            return entity >= 0 && this.requester.isVisible(entity);
        }
    }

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
     * @param requester the user for whom a query is filtered
     * @return the visibility of the rows for the requester
     */
    public Requester forRequester(RightsRequester requester)
    {
        return new Requester(requester);
    }

    /**
     * @param segment the ordinal of the segment in the searcher
     * @return the index of the lowest entity declaring rights for each {@code docref} ordinal of the segment, or
     *     {@code null} if the segment is unknown
     */
    int[] getOrdToEntity(int segment)
    {
        return segment < this.ordToEntity.length ? this.ordToEntity[segment] : null;
    }

    /**
     * @param requester the user for whom a query is filtered
     * @return the verdicts cached for the requester (see {@link VerdictArrays})
     */
    int[] getVerdicts(RightsRequester requester)
    {
        return this.verdicts.get(requester, this.generation);
    }
}

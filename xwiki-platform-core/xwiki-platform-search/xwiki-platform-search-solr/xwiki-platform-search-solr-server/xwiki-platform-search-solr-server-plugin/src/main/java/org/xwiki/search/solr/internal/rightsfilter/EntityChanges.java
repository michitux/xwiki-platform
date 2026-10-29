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
import java.util.List;
import java.util.Set;

/**
 * The verdicts that may have changed from one {@link RightsGeneration} to the next, linked to the changes of the
 * previous generations, so that verdicts computed for an older generation can be updated instead of computed again.
 * The changes are recorded as the indexes of the entities whose verdicts to clear, which stay valid in the next
 * generations: entities keep their index until they are all numbered again, and the entities added later have no
 * verdict in older generations. The oldest changes are forgotten once the newer ones reach a given number of indexes,
 * which bounds the work of updating verdicts.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class EntityChanges
{
    private final long generation;

    private final int[] clearedEntities;

    private final Set<String> changedWikis;

    /** The changes of the previous generation, {@code null} once forgotten. */
    private volatile EntityChanges previous;

    /**
     * @param generation the number of the generation these changes lead to
     * @param clearedEntities the indexes of the entities whose verdicts may have changed, {@code null} if all the
     *     entities were numbered again, which makes the verdicts of the previous generations unusable
     * @param changedWikis the keys of the wikis whose rules changed or that are new, as the rules of the main wiki
     *     apply to all the entities
     * @param previous the changes that led to the previous generation, or {@code null} if there is none
     */
    public EntityChanges(long generation, int[] clearedEntities, Set<String> changedWikis, EntityChanges previous)
    {
        this.generation = generation;
        this.clearedEntities = clearedEntities;
        this.changedWikis = changedWikis;
        this.previous = previous;
    }

    /**
     * @return the number of the generation these changes lead to
     */
    public long getGeneration()
    {
        return this.generation;
    }

    /**
     * Update verdicts computed for an older generation to the generation of these changes.
     *
     * @param verdicts the verdicts, indexed by entity
     * @param since the number of the generation of the verdicts
     * @param entityCount the number of entities of the generation of these changes
     * @param mainWikiKey the key of the main wiki of the requester of the verdicts
     * @return a copy of the verdicts without the ones that may have changed, or {@code null} if they can't be updated
     */
    public byte[] update(byte[] verdicts, long since, int entityCount, String mainWikiKey)
    {
        List<int[]> cleared = new ArrayList<>();
        EntityChanges changes = this;
        while (changes != null && changes.generation > since) {
            if (changes.clearedEntities == null || changes.changedWikis.contains(mainWikiKey)) {
                return null;
            }
            cleared.add(changes.clearedEntities);
            changes = changes.previous;
        }
        if (changes == null || changes.generation != since) {
            // The changes following the given generation were forgotten, or it's a newer generation.
            return null;
        }

        byte[] updated = Arrays.copyOf(verdicts, entityCount);
        for (int[] entities : cleared) {
            for (int entity : entities) {
                updated[entity] = RightsView.UNKNOWN;
            }
        }
        return updated;
    }

    /**
     * Forget the oldest changes so that the kept ones don't clear more than the given number of verdicts.
     *
     * @param maxCleared the maximum number of indexes of the kept changes
     */
    public void truncate(int maxCleared)
    {
        int total = 0;
        for (EntityChanges changes = this; changes != null; changes = changes.previous) {
            total += changes.clearedEntities != null ? changes.clearedEntities.length : 0;
            if (changes.clearedEntities == null || total >= maxCleared) {
                // The changes before can't be used anymore.
                changes.previous = null;
                return;
            }
        }
    }
}

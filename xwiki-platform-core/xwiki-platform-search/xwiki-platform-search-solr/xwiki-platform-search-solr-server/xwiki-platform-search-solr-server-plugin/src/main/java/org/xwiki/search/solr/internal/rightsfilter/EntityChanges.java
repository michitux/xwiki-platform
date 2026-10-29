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

import java.util.HashSet;
import java.util.Set;

/**
 * The entities whose rules changed from one {@link RightsGeneration} to the next, linked to the changes of the previous
 * generations, so that verdicts computed for an older generation can be updated instead of computed again. The oldest
 * changes are forgotten once the newer ones reach a given number of entities.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class EntityChanges
{
    private final long generation;

    private final Set<String> keys;

    /** The changes of the previous generation, {@code null} once forgotten. */
    private volatile EntityChanges previous;

    /**
     * @param generation the number of the generation these changes lead to
     * @param keys the keys of the entities that are new or whose rules changed, {@code null} if all the entities were
     *     numbered again, which makes the verdicts of the previous generations unusable
     * @param previous the changes that led to the previous generation, or {@code null} if there is none
     */
    public EntityChanges(long generation, Set<String> keys, EntityChanges previous)
    {
        this.generation = generation;
        this.keys = keys;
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
     * @param since the number of an older generation
     * @return the keys of the entities that changed after the given generation, up to this one, or {@code null} if
     *     they are unknown
     */
    public Set<String> getKeysSince(long since)
    {
        if (since > this.generation) {
            return null;
        }

        Set<String> result = new HashSet<>();
        for (EntityChanges changes = this; changes != null; changes = changes.previous) {
            if (changes.generation == since) {
                return result;
            }
            if (changes.keys == null) {
                return null;
            }
            result.addAll(changes.keys);
        }

        // The changes following the given generation were forgotten.
        return null;
    }

    /**
     * Forget the oldest changes so that the kept ones don't cover more than the given number of keys.
     *
     * @param maxKeys the maximum number of keys of the kept changes
     */
    public void truncate(int maxKeys)
    {
        int total = 0;
        for (EntityChanges changes = this; changes != null; changes = changes.previous) {
            total += changes.keys != null ? changes.keys.size() : 0;
            if (changes.keys == null || total >= maxKeys) {
                // The changes before can't be used anymore.
                changes.previous = null;
                return;
            }
        }
    }
}

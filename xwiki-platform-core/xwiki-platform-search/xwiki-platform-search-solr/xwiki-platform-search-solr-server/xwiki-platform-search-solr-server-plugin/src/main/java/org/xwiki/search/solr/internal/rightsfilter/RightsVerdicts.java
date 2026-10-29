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

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * The verdicts computed for each requester in a core, indexed by entity. Verdicts are computed for a
 * {@link RightsGeneration}: when a query of a newer generation needs them, the verdicts of the requester are copied
 * without the ones depending on the changed entities. The verdicts of the previous generation are kept next to the new
 * ones, for the queries of the searchers that are still open when the rules change.
 * <p>
 * The cache is bounded by the total size of the verdicts, and evicts the least recently used requesters first.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsVerdicts
{
    /** The default share of the maximum heap size that the verdicts can use. */
    private static final int DEFAULT_HEAP_DIVISOR = 10;

    /** An estimate of the memory used besides the arrays of verdicts, by requester. */
    private static final int ENTRY_OVERHEAD = 256;

    private final Cache<String, Entry> cache;

    /**
     * The verdicts of a requester for at most two generations, replaced (not modified) when they change.
     */
    private static final class Entry
    {
        private final long generation;

        private final byte[] verdicts;

        private final long previousGeneration;

        private final byte[] previousVerdicts;

        Entry(long generation, byte[] verdicts, Entry previous)
        {
            this.generation = generation;
            this.verdicts = verdicts;
            this.previousGeneration = previous != null ? previous.generation : -1;
            this.previousVerdicts = previous != null ? previous.verdicts : null;
        }

        byte[] get(long wantedGeneration)
        {
            if (wantedGeneration == this.generation) {
                return this.verdicts;
            }
            return wantedGeneration == this.previousGeneration ? this.previousVerdicts : null;
        }

        int getWeight()
        {
            return ENTRY_OVERHEAD + this.verdicts.length
                + (this.previousVerdicts != null ? this.previousVerdicts.length : 0);
        }
    }

    /**
     * Use a tenth of the maximum heap size.
     */
    public RightsVerdicts()
    {
        this(Runtime.getRuntime().maxMemory() / DEFAULT_HEAP_DIVISOR);
    }

    /**
     * @param maximumSize the maximum number of bytes of all the verdicts
     */
    public RightsVerdicts(long maximumSize)
    {
        this.cache = Caffeine.newBuilder().maximumWeight(maximumSize)
            .<String, Entry>weigher((key, entry) -> entry.getWeight()).build();
    }

    /**
     * @param requester the user for whom a query is filtered
     * @param generation the generation of the searcher of the query
     * @return the verdicts of the requester for the generation, indexed by entity, initially
     *     {@link RightsView#UNKNOWN} where they aren't known yet
     */
    public byte[] get(RightsRequester requester, RightsGeneration generation)
    {
        Entry entry = this.cache.getIfPresent(requester.getCacheKey());
        byte[] verdicts = entry != null ? entry.get(generation.getNumber()) : null;
        if (verdicts == null) {
            entry = this.cache.asMap().compute(requester.getCacheKey(),
                (key, current) -> update(current, requester, generation));
            verdicts = entry.get(generation.getNumber());
            if (verdicts == null) {
                // A query of a searcher older than the two kept generations, which can only be computed again.
                verdicts = new byte[generation.getEntities().size()];
            }
        }
        return verdicts;
    }

    private static Entry update(Entry current, RightsRequester requester, RightsGeneration generation)
    {
        long number = generation.getNumber();
        if (current == null) {
            return new Entry(number, new byte[generation.getEntities().size()], null);
        } else if (current.get(number) != null) {
            // Added concurrently.
            return current;
        } else if (number > current.generation) {
            byte[] updated = generation.update(requester, current.verdicts, current.generation);
            return new Entry(number,
                updated != null ? updated : new byte[generation.getEntities().size()], current);
        } else if (number > current.previousGeneration) {
            // A query of a searcher that was still open when the rules changed twice.
            byte[] updated = current.previousVerdicts != null
                ? generation.update(requester, current.previousVerdicts, current.previousGeneration) : null;
            return new Entry(current.generation, current.verdicts,
                new Entry(number, updated != null ? updated : new byte[generation.getEntities().size()], null));
        }

        return current;
    }
}

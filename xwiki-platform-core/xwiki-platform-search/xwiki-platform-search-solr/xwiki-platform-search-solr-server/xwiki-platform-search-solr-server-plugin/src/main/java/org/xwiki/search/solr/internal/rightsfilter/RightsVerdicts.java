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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The verdicts computed for each requester, indexed by entity. They are only valid for a given list of entities with
 * given rules, and are shared by all the views with this list: the views of the searchers following commits that
 * didn't change any rule.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsVerdicts
{
    // TODO: replace by a Caffeine cache bounded by the weight of the verdict arrays.
    private static final int MAX_CACHED_REQUESTERS = 1000;

    private final int entityCount;

    private final Map<String, byte[]> verdicts = new ConcurrentHashMap<>();

    /**
     * @param entityCount the number of entities
     */
    public RightsVerdicts(int entityCount)
    {
        this.entityCount = entityCount;
    }

    /**
     * @param requester the user for whom a query is filtered
     * @return the verdicts of the requester, indexed by entity, initially all {@link RightsView#UNKNOWN}
     */
    public byte[] get(RightsRequester requester)
    {
        if (this.verdicts.size() >= MAX_CACHED_REQUESTERS) {
            this.verdicts.clear();
        }

        return this.verdicts.computeIfAbsent(requester.getCacheKey(), key -> new byte[this.entityCount]);
    }
}

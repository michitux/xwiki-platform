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

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import org.apache.lucene.search.IndexSearcher;

/**
 * The {@link RightsView}s of the open searchers, registered by the {@link XWikiRightsSearcherListener} before the
 * searcher serves queries. A searcher without a view hides every document.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsViews
{
    // TODO: remove the views when their searcher closes (weak keys only release them on garbage collection).
    private static final Map<IndexSearcher, RightsView> VIEWS = Collections.synchronizedMap(new WeakHashMap<>());

    private RightsViews()
    {
    }

    /**
     * @param searcher a searcher
     * @param view the view of the searcher
     */
    public static void register(IndexSearcher searcher, RightsView view)
    {
        VIEWS.put(searcher, view);
    }

    /**
     * @param searcher a searcher
     * @return the view of the searcher, or {@code null} if it doesn't have one
     */
    public static RightsView get(IndexSearcher searcher)
    {
        return VIEWS.get(searcher);
    }
}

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

import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.QueryVisitor;
import org.apache.solr.search.DelegatingCollector;
import org.apache.solr.search.ExtendedQueryBase;
import org.apache.solr.search.PostFilter;

/**
 * The post filter keeping only the rows the requester may view.
 * <p>
 * Its identity ({@link #equals(Object)} and {@link #hashCode()}) covers everything about the requester, as Solr uses
 * the filters in the key of its query result cache: two users must never share a cached result.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class XWikiRightsQuery extends ExtendedQueryBase implements PostFilter
{
    /** The minimum cost of a post filter. */
    private static final int POST_FILTER_COST = 100;

    private final RightsRequester requester;

    private final DefaultRightsFilter filter;

    /**
     * @param requester the user for whom the query is filtered
     * @param filter the filter of the core, which holds the views of the searchers
     */
    public XWikiRightsQuery(RightsRequester requester, DefaultRightsFilter filter)
    {
        this.requester = requester;
        this.filter = filter;
    }

    /**
     * @return the user for whom the query is filtered
     */
    public RightsRequester getRequester()
    {
        return this.requester;
    }

    @Override
    public boolean getCache()
    {
        // A post filter is never cached (it doesn't produce a set of documents).
        return false;
    }

    @Override
    public int getCost()
    {
        return Math.max(super.getCost(), POST_FILTER_COST);
    }

    @Override
    public DelegatingCollector getFilterCollector(IndexSearcher searcher)
    {
        return new RightsCollector(this.requester, this.filter.getView(searcher));
    }

    @Override
    public void visit(QueryVisitor visitor)
    {
        visitor.visitLeaf(this);
    }

    @Override
    public boolean equals(Object other)
    {
        return sameClassAs(other) && this.requester.equals(((XWikiRightsQuery) other).requester);
    }

    @Override
    public int hashCode()
    {
        return classHash() * 31 + this.requester.hashCode();
    }

    @Override
    public String toString(String field)
    {
        return "{!" + XWikiRightsQParserPlugin.NAME + " " + this.requester + "}";
    }
}

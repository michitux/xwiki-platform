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

import org.apache.lucene.search.Query;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.search.SolrIndexSearcher;
import org.apache.solr.search.SyntaxError;

/**
 * The rights filter of a search core, which hides the documents the user of a query isn't allowed to view. The entry
 * points of this module ({@link XWikiRightsQParserPlugin} and {@link XWikiRightsSearcherListener}) delegate to it.
 * It's implemented by another module, which needs the Java version of XWiki and is only loaded when the search core
 * runs on it (see {@link RightsFilters}): this module must stay compatible with the oldest Java version supported by
 * Solr.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public interface RightsFilter
{
    /**
     * Prepare the data of the filter for a new searcher, before it serves queries.
     *
     * @param searcher the new searcher
     */
    void prepare(SolrIndexSearcher searcher);

    /**
     * @param localParams the parameters of a {@code {!xwikirights ...}} clause
     * @return the query filtering the results of the query according to the clause
     * @throws SyntaxError if the clause is invalid
     */
    Query parse(SolrParams localParams) throws SyntaxError;

    /**
     * Release the data of the filter, when its core closes.
     */
    void close();
}

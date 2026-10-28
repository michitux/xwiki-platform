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

import org.apache.solr.core.AbstractSolrEventListener;
import org.apache.solr.core.SolrCore;
import org.apache.solr.search.SolrIndexSearcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Builds the {@link RightsView} of each new searcher before Solr registers it, so that queries never build anything.
 * Must be registered for both the {@code firstSearcher} and the {@code newSearcher} events.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class XWikiRightsSearcherListener extends AbstractSolrEventListener
{
    private static final Logger LOGGER = LoggerFactory.getLogger(XWikiRightsSearcherListener.class);

    /**
     * @param core the core of the searchers
     */
    public XWikiRightsSearcherListener(SolrCore core)
    {
        super(core);
    }

    @Override
    public void newSearcher(SolrIndexSearcher newSearcher, SolrIndexSearcher currentSearcher)
    {
        try {
            RightsViews.register(newSearcher, RightsViewBuilder.build(newSearcher.getIndexReader()));
        } catch (Exception e) {
            // Without a view, the rights filter hides everything.
            LOGGER.error("Failed to build the rights of searcher [{}], the rights filter will hide all documents",
                newSearcher.getName(), e);
        }
    }
}

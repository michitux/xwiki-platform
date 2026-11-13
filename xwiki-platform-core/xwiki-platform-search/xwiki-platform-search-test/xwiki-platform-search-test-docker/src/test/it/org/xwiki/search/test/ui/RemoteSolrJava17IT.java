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
package org.xwiki.search.test.ui;

import org.junit.jupiter.api.Nested;
import org.xwiki.test.docker.junit5.UITest;
import org.xwiki.test.docker.junit5.solr.SolrMode;

/**
 * Search tests with a remote Solr running on Java 17, the Java version of the official Solr 9 image, on which the
 * rights filter of the search core is unavailable: the search keeps working and XWiki checks the view right of the
 * results.
 *
 * @version $Id$
 */
@UITest(solrMode = SolrMode.REMOTE, remoteSolrTag = "9", extraJARs = {
    // Solr initialization isn't reliable when it's not part of the WAR.
    "org.xwiki.platform:xwiki-platform-search-solr-query"
})
class RemoteSolrJava17IT
{
    @Nested
    class NestedSolrRightsIT extends SolrRightsIT
    {
        @Override
        protected boolean isFilteredBySolr()
        {
            return false;
        }
    }
}

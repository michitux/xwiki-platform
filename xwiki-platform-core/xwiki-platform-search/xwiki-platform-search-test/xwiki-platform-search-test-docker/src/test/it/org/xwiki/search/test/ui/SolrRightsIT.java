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

import java.util.List;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.repository.test.SolrTestUtils;
import org.xwiki.search.test.po.SolrSearchPage;
import org.xwiki.search.test.po.SolrSearchResult;
import org.xwiki.test.integration.junit.LogCaptureConfiguration;
import org.xwiki.test.ui.TestUtils;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies that the search only shows the pages the current user may view, also in the number of results and in the
 * facets when the search core filters them.
 *
 * @version $Id$
 */
class SolrRightsIT
{
    private static final String PUBLIC_FACET = "SolrRightsPublic\n2";

    private static final String ALL_FACET = "SolrRightsRestricted\n3\nSolrRightsPublic\n2";

    /**
     * @return {@code true} if the search core filters the pages the user may not view, {@code false} if it can't (its
     *     Solr runs on a Java version older than 21) and XWiki only removes them from the returned results
     */
    protected boolean isFilteredBySolr()
    {
        return true;
    }

    @Test
    @Order(1)
    void restrictedPagesAreNotCounted(TestUtils setup, LogCaptureConfiguration logCaptureConfiguration)
        throws Exception
    {
        setup.loginAsSuperAdmin();

        String user = "SolrRightsUser";
        String password = "pass";
        setup.createUser(user, password, null);

        String matchedWord = "Vermillionesque";
        SpaceReference publicSpace = new SpaceReference("xwiki", "SolrRightsPublic");
        SpaceReference restrictedSpace = new SpaceReference("xwiki", "SolrRightsRestricted");
        for (int i = 1; i <= 2; i++) {
            setup.rest().savePage(new DocumentReference("Page" + i, publicSpace), matchedWord, "Public " + i);
        }
        for (int i = 1; i <= 3; i++) {
            setup.rest().savePage(new DocumentReference("Page" + i, restrictedSpace), matchedWord, "Restricted " + i);
        }
        // Allowing view to the user denies it to everyone else.
        setup.setRightsOnSpace(restrictedSpace, "", "XWiki." + user, "view", true);

        new SolrTestUtils(setup).waitEmptyQueue();

        // Guests only find the public pages.
        setup.forceGuestUser();
        SolrSearchPage searchPage = SolrSearchPage.gotoPage().search(matchedWord).setResultsPerPage(10, true);
        assertThat(getTitles(searchPage), containsInAnyOrder("Public 1", "Public 2"));
        assertEquals(2, searchPage.getTotalResultsCount());
        searchPage.toggleSpaceFacet();
        if (isFilteredBySolr()) {
            // Solr doesn't count the restricted pages, so the pagination and the facets match what guests see.
            assertEquals(PUBLIC_FACET, searchPage.getSpaceFacetContent());
            searchPage = searchPage.setResultsPerPage(1, true);
            assertEquals(1, searchPage.getSearchResults().size());
            assertEquals(2, searchPage.getTotalResultsCount());
        } else {
            // XWiki removes the restricted pages from the results, but the facets computed by Solr still count them.
            assertEquals(ALL_FACET, searchPage.getSpaceFacetContent());
            // XWiki warns once when its probe finds the filter unavailable, and Solr logs the rejected probe.
            logCaptureConfiguration.registerExpected(
                "The search core doesn't support filtering the results according to the view right",
                "XWiki rights filter unavailable: Solr runs on Java 17");
        }

        // The user allowed to view the restricted space finds all the pages.
        setup.login(user, password);
        searchPage = SolrSearchPage.gotoPage().search(matchedWord).setResultsPerPage(1, true);
        assertEquals(1, searchPage.getSearchResults().size());
        assertEquals(5, searchPage.getTotalResultsCount());
        searchPage.toggleSpaceFacet();
        assertEquals(ALL_FACET, searchPage.getSpaceFacetContent());
    }

    private static List<String> getTitles(SolrSearchPage searchPage)
    {
        return searchPage.getSearchResults().stream().map(SolrSearchResult::getTitle).toList();
    }
}

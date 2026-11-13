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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.apache.solr.client.solrj.SolrQuery;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.embedded.EmbeddedSolrServer;
import org.apache.solr.client.solrj.response.FacetField;
import org.apache.solr.client.solrj.response.QueryResponse;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.SolrInputDocument;
import org.apache.solr.core.CoreContainer;
import org.apache.solr.core.SolrCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsTableCodec;
import org.xwiki.search.solr.internal.rightsfilter.contract.RuleToken;
import org.xwiki.search.solr.internal.rightsfilter.contract.ViewRights;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SimplePortableSecurityRule;
import org.xwiki.test.junit5.XWikiTempDir;
import org.xwiki.test.junit5.XWikiTempDirExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Validates the {@code xwikirights} post filter on an embedded Solr core: results, counts and facets only consider the
 * rows the requester may view, for every kind of row, and follow the changes of the indexed rules.
 *
 * @version $Id$
 */
@ExtendWith(XWikiTempDirExtension.class)
class XWikiRightsFilterTest
{
    private static final String MAIN_WIKI = "xwiki:";

    private static final String ALICE = "xwiki:XWiki.Alice";

    private static final String BOB = "xwiki:XWiki.Bob";

    private static final String CAROL = "sub:XWiki.Carol";

    private static final String DAVE = "xwiki:XWiki.Dave";

    private static final String PRIVATE_GROUP = "xwiki:XWiki.PrivateGroup";

    private static final String ALL_GROUP = "xwiki:XWiki.XWikiAllGroup";

    private static final String VIEW = "view";

    private static final String EDIT = "edit";

    private static final String SPACE = "space";

    private static final String PRIVATE_SPACE = "xwiki:Private";

    private static final String PRIVATE_PREFERENCES = "xwiki:Private.WebPreferences";

    private static final String PRIVATE_PAGE = "xwiki:Private.Page";

    private static final String PRIVATE_ATTACHMENT = "xwiki:Private.Page@file.txt";

    private static final String MAIN_HOME = "xwiki:Main.WebHome";

    private static final String MAIN_SECRET = "xwiki:Main.Secret";

    private static final String EDITABLE = "xwiki:Main.Editable";

    private static final String OPAQUE = "xwiki:Main.Opaque";

    private static final String WIKI_PREFERENCES = "xwiki:XWiki.XWikiPreferences";

    private static final String SUB_PAGE = "sub:Main.Page";

    private static final String RIGHTS = RightsTableCodec.encode(ViewRights.select(Right.values()));

    @XWikiTempDir
    private File solrHome;

    private CoreContainer container;

    private EmbeddedSolrServer server;


    @BeforeEach
    void beforeEach() throws Exception
    {
        Path source = Paths.get(getClass().getResource("/rightsfilter").toURI());
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path target = this.solrHome.toPath().resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(file, target);
                }
            }
        }
        this.container = CoreContainer.createAndLoad(this.solrHome.toPath());
        this.server = new EmbeddedSolrServer(this.container, "rights");

        add(MAIN_HOME, MAIN_HOME);
        add(WIKI_PREFERENCES, WIKI_PREFERENCES,
            rule(MAIN_WIKI, 0, RuleState.DENY, List.of(VIEW), List.of(DAVE), List.of()));
        add(PRIVATE_PREFERENCES, PRIVATE_PREFERENCES,
            rule("xwiki:Private.", 0, RuleState.ALLOW, List.of(VIEW), List.of(), List.of(PRIVATE_GROUP)));
        add(PRIVATE_PAGE, PRIVATE_PAGE);
        add(PRIVATE_ATTACHMENT, PRIVATE_PAGE);
        add(MAIN_SECRET, MAIN_SECRET, rule(MAIN_SECRET, 0, RuleState.DENY, List.of(VIEW), List.of(BOB), List.of()));
        // An allow of edit grants view to Bob, without denying it to others (unlike an allow of view).
        add(EDITABLE, EDITABLE, rule(EDITABLE, 0, RuleState.ALLOW, List.of(EDIT), List.of(BOB), List.of()));
        add(OPAQUE, OPAQUE, RuleToken.opaque(TestKeys.key(OPAQUE), 0).encode());
        add(SUB_PAGE, SUB_PAGE);
        this.server.commit();
    }

    @AfterEach
    void afterEach() throws IOException
    {
        if (this.container != null) {
            this.container.shutdown();
        }
    }

    private static String rule(String key, int sequence, RuleState state, List<String> rights, List<String> users,
        List<String> groups)
    {
        return RuleToken.acl(TestKeys.key(key), sequence, new SimplePortableSecurityRule(state, rights,
            users.stream().map(TestKeys::document).toList(), groups.stream().map(TestKeys::document).toList()))
            .encode();
    }

    private void add(String id, String docRef, String... rules) throws IOException, SolrServerException
    {
        SolrInputDocument document = new SolrInputDocument();
        document.setField("id", id);
        document.setField("type", id.contains("@") ? "ATTACHMENT" : "DOCUMENT");
        document.setField(SPACE, docRef.substring(0, docRef.lastIndexOf('.')));
        document.setField(RightsViewBuilder.DOCREF_FIELD, TestKeys.key(docRef));
        for (String rule : rules) {
            document.addField(RightsViewBuilder.RULES_FIELD, rule);
        }
        this.server.add(document);
    }


    private static String filter(String settlement, String user, String... groups)
    {
        return new RightsClause(user != null ? TestKeys.key(user) : null,
            Stream.of(groups).map(TestKeys::key).toList(), RIGHTS, settlement).encode();
    }

    private QueryResponse search(String user, String... groups) throws IOException, SolrServerException
    {
        return searchWithSettlement(RightsFilterContract.SETTLEMENT_DEFAULT, user, groups);
    }

    private QueryResponse searchWithSettlement(String settlement, String user, String... groups)
        throws IOException, SolrServerException
    {
        SolrQuery query = new SolrQuery("*:*");
        query.addFilterQuery(filter(settlement, user, groups));
        query.setRows(100);
        query.setFacet(true);
        query.addFacetField(SPACE);
        query.setFacetMinCount(1);
        return this.server.query(query);
    }

    private Set<String> ids(QueryResponse response)
    {
        Set<String> ids = new TreeSet<>();
        for (SolrDocument document : response.getResults()) {
            ids.add((String) document.getFieldValue("id"));
        }
        assertEquals(ids.size(), response.getResults().getNumFound());
        return ids;
    }

    private Map<String, Long> spaces(QueryResponse response)
    {
        Map<String, Long> counts = new HashMap<>();
        FacetField facet = response.getFacetField(SPACE);
        for (FacetField.Count count : facet.getValues()) {
            counts.put(count.getName(), count.getCount());
        }
        return counts;
    }

    @Test
    void guest() throws Exception
    {
        QueryResponse response = search(null);

        assertEquals(Set.of(MAIN_HOME, MAIN_SECRET, EDITABLE, WIKI_PREFERENCES, SUB_PAGE), ids(response));
        assertEquals(Map.of("xwiki:Main", 3L, "xwiki:XWiki", 1L, "sub:Main", 1L), spaces(response));
    }

    @Test
    void groupMember() throws Exception
    {
        QueryResponse response = search(ALICE, PRIVATE_GROUP);

        assertEquals(Set.of(MAIN_HOME, MAIN_SECRET, EDITABLE, WIKI_PREFERENCES, SUB_PAGE, PRIVATE_PREFERENCES,
            PRIVATE_PAGE, PRIVATE_ATTACHMENT), ids(response));
        assertEquals(3L, spaces(response).get(PRIVATE_SPACE));
    }

    @Test
    void deniedUser() throws Exception
    {
        assertEquals(Set.of(MAIN_HOME, EDITABLE, WIKI_PREFERENCES, SUB_PAGE), ids(search(BOB)));
    }

    @Test
    void localUserOfAnotherWiki() throws Exception
    {
        // The local users of a sub-wiki are denied what no rule decides in other wikis.
        assertEquals(Set.of(SUB_PAGE), ids(search(CAROL)));
    }

    @Test
    void mainWikiRulesApplyToSubWikis() throws Exception
    {
        assertEquals(Set.of(), ids(search(DAVE)));
    }

    @Test
    void usersDontShareCachedResults() throws Exception
    {
        assertEquals(5, ids(search(null)).size());
        assertEquals(8, ids(search(ALICE, PRIVATE_GROUP)).size());
        assertEquals(5, ids(search(ALICE)).size());
    }

    @Test
    void ruleChanges() throws Exception
    {
        // Remove the rule of the private space.
        add(PRIVATE_PREFERENCES, PRIVATE_PREFERENCES);
        this.server.commit();

        assertEquals(Set.of(MAIN_HOME, MAIN_SECRET, EDITABLE, WIKI_PREFERENCES, SUB_PAGE, PRIVATE_PREFERENCES,
            PRIVATE_PAGE, PRIVATE_ATTACHMENT), ids(search(null)));

        // Restrict a page of the space to Bob, and Main.Secret becomes visible to Bob.
        add(PRIVATE_PAGE, PRIVATE_PAGE,
            rule(PRIVATE_PAGE, 0, RuleState.ALLOW, List.of(VIEW), List.of(BOB), List.of()));
        add(MAIN_SECRET, MAIN_SECRET);
        this.server.commit();

        assertEquals(Set.of(MAIN_HOME, MAIN_SECRET, EDITABLE, WIKI_PREFERENCES, SUB_PAGE, PRIVATE_PREFERENCES),
            ids(search(null)));
        assertEquals(Set.of(MAIN_HOME, MAIN_SECRET, EDITABLE, WIKI_PREFERENCES, SUB_PAGE, PRIVATE_PREFERENCES,
            PRIVATE_PAGE, PRIVATE_ATTACHMENT), ids(search(BOB)));
    }

    @Test
    void missingParameters()
    {
        SolrQuery query = new SolrQuery("*:*");
        query.addFilterQuery("{!xwikirights}");

        List<Exception> errors = new ArrayList<>();
        errors.add(assertThrows(SolrException.class, () -> this.server.query(query)));
        assertEquals(400, ((SolrException) errors.get(0)).code());
    }

    @Test
    void prioritizingSettlement() throws Exception
    {
        // The group of all users has a lower priority than other groups.
        add(MAIN_SECRET, MAIN_SECRET,
            rule(MAIN_SECRET, 0, RuleState.DENY, List.of(VIEW), List.of(), List.of(ALL_GROUP)),
            rule(MAIN_SECRET, 1, RuleState.ALLOW, List.of(VIEW), List.of(), List.of(PRIVATE_GROUP)));
        this.server.commit();

        assertEquals(Set.of(MAIN_HOME, EDITABLE, WIKI_PREFERENCES, SUB_PAGE), ids(search(BOB, ALL_GROUP)));
        assertEquals(Set.of(MAIN_HOME, EDITABLE, WIKI_PREFERENCES, SUB_PAGE, PRIVATE_PREFERENCES, PRIVATE_PAGE,
            PRIVATE_ATTACHMENT), ids(search(ALICE, ALL_GROUP, PRIVATE_GROUP)));
        assertEquals(Set.of(MAIN_HOME, MAIN_SECRET, EDITABLE, WIKI_PREFERENCES, SUB_PAGE, PRIVATE_PREFERENCES,
            PRIVATE_PAGE, PRIVATE_ATTACHMENT),
            ids(searchWithSettlement(RightsFilterContract.SETTLEMENT_PRIORITIZING, ALICE, ALL_GROUP, PRIVATE_GROUP)));
    }

    @Test
    void unknownRuleTypesHideWhatTheyGovern() throws Exception
    {
        add(MAIN_HOME, MAIN_HOME, TestKeys.key(MAIN_HOME) + "|0|extension|1|data",
            TestKeys.key(MAIN_HOME) + "|1|acl|2|A|view||");
        add(SUB_PAGE, SUB_PAGE, "not a rule");
        this.server.commit();

        assertEquals(Set.of(MAIN_SECRET, EDITABLE, WIKI_PREFERENCES), ids(search(null)));
    }

    @Test
    void probe() throws Exception
    {
        SolrQuery query = new SolrQuery("*:*");
        query.addFilterQuery(RightsClause.probe());
        query.setRows(0);

        assertEquals(9, this.server.query(query).getResults().getNumFound());
    }

    @Test
    void invalidClauses()
    {
        for (String clause : List.of("{!xwikirights f=2 probe=true}", "{!xwikirights f=1 rights=x settlement=default}",
            "{!xwikirights f=1 rights=" + RIGHTS + " settlement=other}")) {
            SolrQuery query = new SolrQuery("*:*");
            query.addFilterQuery(clause);
            SolrException error = assertThrows(SolrException.class, () -> this.server.query(query), clause);
            assertEquals(400, error.code(), clause);
        }
    }

    @Test
    void viewsAreRemovedWithTheirSearcher() throws Exception
    {
        DefaultRightsFilter filter;
        try (SolrCore core = this.container.getCore("rights")) {
            filter = (DefaultRightsFilter) RightsFilters.get(core, -1);
        }
        int views = filter.getViewCount();

        for (int i = 0; i < 3; i++) {
            add(SUB_PAGE, SUB_PAGE);
            this.server.commit();
        }

        // Only the views of the open searchers are kept.
        assertEquals(views, filter.getViewCount());
    }
}

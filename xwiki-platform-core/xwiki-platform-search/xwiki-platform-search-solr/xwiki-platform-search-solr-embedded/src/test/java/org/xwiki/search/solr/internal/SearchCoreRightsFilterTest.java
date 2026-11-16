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
package org.xwiki.search.solr.internal;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import org.apache.commons.io.FileUtils;
import org.apache.lucene.index.DocValuesType;
import org.apache.lucene.index.FieldInfo;
import org.apache.lucene.util.Version;
import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrQuery;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrInputDocument;
import org.apache.solr.core.PluginInfo;
import org.apache.solr.core.SolrCore;
import org.apache.solr.core.SolrEventListener;
import org.apache.solr.search.QParserPlugin;
import org.apache.solr.search.SolrIndexSearcher;
import org.apache.solr.util.RefCounted;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.configuration.ConfigurationSource;
import org.xwiki.environment.Environment;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.search.solr.Solr;
import org.xwiki.search.solr.internal.api.FieldUtils;
import org.xwiki.search.solr.internal.rights.SolrRightsFilter;
import org.xwiki.search.solr.internal.rights.SolrRightsMetadataExtractor;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;
import org.xwiki.search.solr.test.EmbeddedSolrComponentList;
import org.xwiki.security.DefaultSecurityReferenceFactory;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.AuthorizationManagerConfiguration;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityEntryReader;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SecurityRuleEntry;
import org.xwiki.security.authorization.SimplePortableSecurityRule;
import org.xwiki.security.authorization.TestRights;
import org.xwiki.security.internal.XWikiBridge;
import org.xwiki.test.annotation.AfterComponent;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.XWikiTempDir;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectComponentManager;
import org.xwiki.test.mockito.MockitoComponentManager;
import org.xwiki.user.group.GroupManager;
import org.xwiki.wiki.descriptor.WikiDescriptorManager;

import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Runs the rights filter on the real search core, as assembled for XWiki, with the rows and clauses produced by the
 * real {@link SolrRightsMetadataExtractor} and {@link SolrRightsFilter}: checks that the configuration of the core
 * matches the names shared with XWiki and that Solr hides what XWiki's security rules hide.
 *
 * @version $Id$
 */
@ComponentTest
@EmbeddedSolrComponentList
@ReferenceComponentList
@ComponentList({ SolrRightsMetadataExtractor.class, SolrRightsFilter.class, DefaultSecurityReferenceFactory.class })
class SearchCoreRightsFilterTest
{
    private static final String SEARCH_CORE = SolrClientInstance.CORE_NAME + '_' + Version.LATEST.major;

    private static final String MAIN_WIKI = "xwiki";

    private static final String XWIKI_SPACE = "XWiki";

    private static final String VIEW = "view";

    private static final String CUSTOM_RIGHT = "searchCoreRightsFilterTestRight";

    private static final DocumentReference ALICE = new DocumentReference(MAIN_WIKI, XWIKI_SPACE, "Alice");

    private static final DocumentReference BOB = new DocumentReference(MAIN_WIKI, XWIKI_SPACE, "Bob");

    private static final DocumentReference DAVE = new DocumentReference(MAIN_WIKI, XWIKI_SPACE, "Dave");

    private static final DocumentReference ERIN = new DocumentReference(MAIN_WIKI, XWIKI_SPACE, "Erin");

    private static final DocumentReference PRIVATE_GROUP = new DocumentReference(MAIN_WIKI, XWIKI_SPACE, "Private");

    private static final DocumentReference ALL_GROUP = new DocumentReference(MAIN_WIKI, XWIKI_SPACE, "XWikiAllGroup");

    private static final DocumentReference WIKI_PREFERENCES =
        new DocumentReference(MAIN_WIKI, XWIKI_SPACE, "XWikiPreferences");

    private static final DocumentReference HOME = new DocumentReference(MAIN_WIKI, "Main", "WebHome");

    private static final DocumentReference SECRET = new DocumentReference(MAIN_WIKI, "Main", "Secret");

    private static final DocumentReference GROUPS = new DocumentReference(MAIN_WIKI, "Main", "Groups");

    private static final DocumentReference OPAQUE = new DocumentReference(MAIN_WIKI, "Main", "Opaque");

    private static final DocumentReference PRIVATE_PREFERENCES =
        new DocumentReference(MAIN_WIKI, "Private", "WebPreferences");

    private static final DocumentReference PRIVATE_PAGE = new DocumentReference(MAIN_WIKI, "Private", "Page");

    private static final DocumentReference PRIVATE_CUSTOM = new DocumentReference(MAIN_WIKI, "Private", "Custom");

    private static final DocumentReference SUB_PAGE = new DocumentReference("sub", "Main", "Page");

    private static final String PRIVATE_PAGE_FRENCH = "xwiki:Private.Page;fr";

    private static final String PRIVATE_ATTACHMENT = "xwiki:Private.Page@file.txt";

    /** What the guest user and the users without special rules see. */
    private static final Set<String> COMMON = Set.of(id(HOME), id(SECRET), id(WIKI_PREFERENCES), id(SUB_PAGE));

    private static final Set<String> PRIVATE = Set.of(id(PRIVATE_PREFERENCES), id(PRIVATE_PAGE), PRIVATE_PAGE_FRENCH,
        PRIVATE_ATTACHMENT, id(PRIVATE_CUSTOM));

    @XWikiTempDir
    private File permanentDirectory;

    @InjectComponentManager
    private MockitoComponentManager componentManager;

    private SecurityEntryReader securityEntryReader;

    private AuthorizationManagerConfiguration authorizationConfiguration;

    private GroupManager groupManager;

    private Right customRight;

    private SolrClient client;

    @AfterComponent
    public void afterComponent() throws Exception
    {
        ConfigurationSource xwikiProperties =
            this.componentManager.registerMockComponent(ConfigurationSource.class, "xwikiproperties");
        when(xwikiProperties.getProperty(anyString(), anyString())).then(invocation -> invocation.getArgument(1));
        Environment environment = this.componentManager.registerMockComponent(Environment.class);
        when(environment.getPermanentDirectory()).then(invocation -> this.permanentDirectory);

        XWikiBridge xwikiBridge = this.componentManager.registerMockComponent(XWikiBridge.class);
        when(xwikiBridge.getMainWikiReference()).thenReturn(new WikiReference(MAIN_WIKI));
        when(xwikiBridge.toCompatibleEntityReference(any())).then(invocation -> invocation.getArgument(0));

        WikiDescriptorManager wikiDescriptorManager =
            this.componentManager.registerMockComponent(WikiDescriptorManager.class);
        when(wikiDescriptorManager.getMainWikiId()).thenReturn(MAIN_WIKI);
        when(wikiDescriptorManager.getAllIds()).thenReturn(List.of(MAIN_WIKI, "sub"));

        this.securityEntryReader = this.componentManager.registerMockComponent(SecurityEntryReader.class);
        this.authorizationConfiguration =
            this.componentManager.registerMockComponent(AuthorizationManagerConfiguration.class);
        when(this.authorizationConfiguration.getAuthorizationSettler()).thenReturn("default");
        this.groupManager = this.componentManager.registerMockComponent(GroupManager.class);
        this.componentManager.registerMockComponent(AuthorizationManager.class);
    }

    @BeforeEach
    void beforeEach() throws Exception
    {
        FileUtils.deleteDirectory(this.permanentDirectory);
        this.permanentDirectory.mkdirs();

        this.customRight = TestRights.register(CUSTOM_RIGHT, Set.of(Right.VIEW));

        when(this.securityEntryReader.read(any())).then(invocation -> entry(invocation.getArgument(0)));
        mockGroups(ALICE, ALL_GROUP, PRIVATE_GROUP);
        mockGroups(BOB, ALL_GROUP);
        mockGroups(DAVE, ALL_GROUP);
        mockGroups(ERIN, ALL_GROUP);

        // A wiki rule, which also applies to the sub-wikis.
        mockRules(WIKI_PREFERENCES.getWikiReference(), rule(RuleState.DENY, Set.of(VIEW), List.of(DAVE), List.of()));
        // A space rule for a group, which denies view to the others.
        mockRules(PRIVATE_PREFERENCES.getLastSpaceReference(),
            rule(RuleState.ALLOW, Set.of(VIEW), List.of(), List.of(PRIVATE_GROUP)));
        // A document rule.
        mockRules(SECRET, rule(RuleState.DENY, Set.of(VIEW), List.of(BOB), List.of()));
        // A custom right implying view, which overrides the rule of the space for Erin.
        mockRules(PRIVATE_CUSTOM, rule(RuleState.ALLOW, Set.of(CUSTOM_RIGHT), List.of(ERIN), List.of()));
        // Rules on two groups of the same user, which the settlements resolve differently (the allow also denies view
        // to the users outside the group).
        mockRules(GROUPS, rule(RuleState.DENY, Set.of(VIEW), List.of(), List.of(ALL_GROUP)),
            rule(RuleState.ALLOW, Set.of(VIEW), List.of(), List.of(PRIVATE_GROUP)));
        // A rule that can't be indexed, which hides what it governs.
        SecurityRule opaqueRule = mock();
        when(opaqueRule.getState()).thenReturn(RuleState.DENY);
        when(opaqueRule.match(Right.VIEW)).thenReturn(true);
        mockRules(OPAQUE, opaqueRule);

        Solr solr = this.componentManager.getInstance(Solr.class);
        this.client = solr.getClient("search");
        for (DocumentReference document : List.of(HOME, SECRET, GROUPS, OPAQUE, WIKI_PREFERENCES, PRIVATE_PREFERENCES,
            PRIVATE_PAGE, PRIVATE_CUSTOM, SUB_PAGE))
        {
            add(id(document), document, true);
        }
        add(PRIVATE_PAGE_FRENCH, new DocumentReference(PRIVATE_PAGE, Locale.FRENCH), false);
        add(PRIVATE_ATTACHMENT, PRIVATE_PAGE, false);
        this.client.commit();
    }

    @AfterEach
    void afterEach()
    {
        TestRights.unregister(this.customRight);
    }

    private static String id(DocumentReference document)
    {
        return document.getWikiReference().getName() + ':' + document.getLastSpaceReference().getName() + '.'
            + document.getName();
    }

    private static SecurityRuleEntry entry(SecurityReference reference, SecurityRule... rules)
    {
        SecurityRuleEntry entry = mock();
        when(entry.getReference()).thenReturn(reference);
        when(entry.getRules()).thenReturn(List.of(rules));
        return entry;
    }

    private static SimplePortableSecurityRule rule(RuleState state, Set<String> rights,
        Collection<DocumentReference> users, Collection<DocumentReference> groups)
    {
        return new SimplePortableSecurityRule(state, rights, users, groups);
    }

    private void mockRules(EntityReference entity, SecurityRule... rules) throws Exception
    {
        when(this.securityEntryReader.read(argThat(reference -> reference != null
            && entity.equals(reference.getOriginalReference()))))
            .then(invocation -> entry(invocation.getArgument(0), rules));
    }

    private void mockGroups(DocumentReference user, DocumentReference... groups) throws Exception
    {
        when(this.groupManager.getGroups(eq(user), any(), eq(true))).thenReturn(List.of(groups));
    }

    private void add(String id, DocumentReference document, boolean defaultLocale) throws Exception
    {
        SolrRightsMetadataExtractor extractor = this.componentManager.getInstance(SolrRightsMetadataExtractor.class);
        SolrInputDocument row = new SolrInputDocument();
        row.setField(FieldUtils.ID, id);
        row.setField(FieldUtils.DOC_REF, extractor.getDocumentKey(document));
        if (defaultLocale) {
            extractor.setRules(document, row);
        }
        this.client.add(row);
    }

    private Set<String> search(DocumentReference user) throws Exception
    {
        SolrRightsFilter filter = this.componentManager.getInstance(SolrRightsFilter.class);
        SolrQuery query = new SolrQuery("*:*");
        query.addFilterQuery(filter.getFilterQuery(user));
        query.setRows(100);
        Set<String> ids = new TreeSet<>();
        for (SolrDocument document : this.client.query(query).getResults()) {
            ids.add((String) document.getFieldValue(FieldUtils.ID));
        }
        return ids;
    }

    @SafeVarargs
    private static Set<String> union(Set<String>... sets)
    {
        Set<String> union = new TreeSet<>();
        for (Set<String> set : sets) {
            union.addAll(set);
        }
        return union;
    }

    @Test
    void configurationMatchesTheContract() throws Exception
    {
        EmbeddedSolr solr = (EmbeddedSolr) this.componentManager.getInstance(Solr.class, EmbeddedSolr.TYPE);
        try (SolrCore core = solr.getContainer().getCore(SEARCH_CORE)) {
            QParserPlugin parser = core.getQueryPlugin(RightsFilterContract.PARSER);
            assertNotNull(parser);
            assertEquals("org.xwiki.search.solr.internal.rightsfilter.XWikiRightsQParserPlugin",
                parser.getClass().getName());

            // The listener prepares the data of the filter for every searcher, including the first one.
            List<String> events = new ArrayList<>();
            for (PluginInfo info : core.getSolrConfig().getPluginInfos(SolrEventListener.class.getName())) {
                if (info.className.equals("org.xwiki.search.solr.internal.rightsfilter.XWikiRightsSearcherListener")) {
                    events.add(info.attributes.get("event"));
                }
            }
            assertEquals(List.of("newSearcher", "firstSearcher"), events);

            // The filter reads these fields as sorted doc values.
            RefCounted<SolrIndexSearcher> searcher = core.getSearcher();
            try {
                FieldInfo docRef = searcher.get().getSlowAtomicReader().getFieldInfos()
                    .fieldInfo(RightsFilterContract.FIELD_DOC_REF);
                assertEquals(DocValuesType.SORTED, docRef.getDocValuesType());
                FieldInfo rules = searcher.get().getSlowAtomicReader().getFieldInfos()
                    .fieldInfo(RightsFilterContract.FIELD_ACL_RULES);
                assertEquals(DocValuesType.SORTED_SET, rules.getDocValuesType());
            } finally {
                searcher.decref();
            }
        }

        SolrQuery probe = new SolrQuery("*:*");
        probe.addFilterQuery(RightsClause.probe());
        probe.setRows(0);
        assertEquals(11, this.client.query(probe).getResults().getNumFound());
    }

    @Test
    void guest() throws Exception
    {
        assertEquals(COMMON, search(null));
    }

    @Test
    void groupMemberSeesTheSpaceOfTheGroup() throws Exception
    {
        // A deny wins over an allow of the same level with the default settlement.
        assertEquals(union(COMMON, PRIVATE), search(ALICE));
    }

    @Test
    void documentRule() throws Exception
    {
        assertEquals(Set.of(id(HOME), id(WIKI_PREFERENCES), id(SUB_PAGE)), search(BOB));
    }

    @Test
    void mainWikiRuleAppliesToSubWikis() throws Exception
    {
        assertEquals(Set.of(), search(DAVE));
    }

    @Test
    void customRightImplyingView() throws Exception
    {
        assertEquals(union(COMMON, Set.of(id(PRIVATE_CUSTOM))), search(ERIN));
    }

    @Test
    void prioritizingSettlement() throws Exception
    {
        when(this.authorizationConfiguration.getAuthorizationSettler()).thenReturn("priority");

        // The group of all users has a lower priority than the other groups.
        assertEquals(union(COMMON, PRIVATE, Set.of(id(GROUPS))), search(ALICE));
    }
}

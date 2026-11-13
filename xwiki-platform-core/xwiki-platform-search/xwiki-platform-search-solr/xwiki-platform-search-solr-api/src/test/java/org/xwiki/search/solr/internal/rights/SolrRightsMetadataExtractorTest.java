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
package org.xwiki.search.solr.internal.rights;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.apache.solr.common.SolrInputDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.search.solr.internal.api.FieldUtils;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RuleToken;
import org.xwiki.security.DefaultSecurityReferenceFactory;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.authorization.AuthorizationException;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityEntryReader;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SecurityRuleEntry;
import org.xwiki.security.authorization.SimplePortableSecurityRule;
import org.xwiki.security.internal.XWikiBridge;
import org.xwiki.test.LogLevel;
import org.xwiki.test.annotation.ComponentList;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.test.reference.ReferenceComponentList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link SolrRightsMetadataExtractor}.
 *
 * @version $Id$
 */
@ComponentTest
@ReferenceComponentList
@ComponentList(DefaultSecurityReferenceFactory.class)
class SolrRightsMetadataExtractorTest
{
    private static final WikiReference WIKI = new WikiReference("wiki");

    private static final DocumentReference USER = new DocumentReference("wiki", "XWiki", "User");

    private static final DocumentReference GROUP = new DocumentReference("wiki", "XWiki", "Group");

    @InjectMockComponents
    private SolrRightsMetadataExtractor extractor;

    @MockComponent
    private SecurityEntryReader securityEntryReader;

    @MockComponent
    private XWikiBridge xwikiBridge;

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @BeforeEach
    void beforeEach() throws Exception
    {
        when(this.xwikiBridge.getMainWikiReference()).thenReturn(new WikiReference("xwiki"));
        when(this.xwikiBridge.toCompatibleEntityReference(any())).then(invocation -> invocation.getArgument(0));
        when(this.securityEntryReader.read(any())).then(invocation -> entry(invocation.getArgument(0)));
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

    private void mockRules(EntityReference entity, SecurityRule... rules) throws AuthorizationException
    {
        when(this.securityEntryReader.read(SecurityReferenceMatcher.of(entity)))
            .then(invocation -> entry(invocation.getArgument(0), rules));
    }

    private List<RuleToken> extract(DocumentReference documentReference)
    {
        SolrInputDocument solrDocument = new SolrInputDocument();
        this.extractor.setRules(documentReference, solrDocument);
        Collection<Object> values = solrDocument.getFieldValues(FieldUtils.ACL_RULES);
        return values == null ? List.of()
            : values.stream().map(value -> RuleToken.decode((String) value)).toList();
    }

    @Test
    void keys()
    {
        DocumentReference document = new DocumentReference("wiki", Arrays.asList("A.B", "C"), "Page", Locale.FRENCH);

        assertEquals("wiki/A%2EB/C/Page", this.extractor.getDocumentKey(document));
    }

    @Test
    void documentRules() throws Exception
    {
        DocumentReference document = new DocumentReference("wiki", "Space", "Page");
        SimplePortableSecurityRule creatorRule = rule(RuleState.ALLOW, Set.of("creator"), List.of(USER), List.of());
        SimplePortableSecurityRule viewRule =
            rule(RuleState.ALLOW, Set.of("view", "comment"), Arrays.asList(USER, null), List.of(GROUP));
        SimplePortableSecurityRule editDenyRule = rule(RuleState.DENY, Set.of("edit"), List.of(USER), List.of());
        mockRules(document, creatorRule, viewRule, editDenyRule);

        List<RuleToken> tokens = extract(new DocumentReference(document, Locale.FRENCH));

        // The creator rule and the edit deny without edit allow can't affect the view right.
        assertEquals(1, tokens.size());
        RuleToken token = tokens.get(0);
        assertEquals("wiki/Space/Page", token.getEntityKey());
        assertEquals(viewRule, token.toRule(EntityKeys::getDocumentReference));
    }

    @Test
    void spaceAndWikiRules() throws Exception
    {
        DocumentReference webPreferences = new DocumentReference("wiki", "Space", "WebPreferences");
        DocumentReference wikiPreferences = new DocumentReference("wiki", "XWiki", "XWikiPreferences");
        mockRules(webPreferences.getLastSpaceReference(),
            rule(RuleState.DENY, Set.of("view"), List.of(), List.of(GROUP)));
        SimplePortableSecurityRule adminRule = rule(RuleState.ALLOW, Set.of("admin"), List.of(USER), List.of());
        mockRules(WIKI, adminRule);

        List<RuleToken> spaceTokens = extract(webPreferences);
        assertEquals(1, spaceTokens.size());
        assertEquals("wiki/Space/", spaceTokens.get(0).getEntityKey());

        List<RuleToken> wikiTokens = extract(wikiPreferences);
        assertEquals(1, wikiTokens.size());
        assertEquals("wiki/", wikiTokens.get(0).getEntityKey());
        assertEquals(adminRule, wikiTokens.get(0).toRule(EntityKeys::getDocumentReference));

        // XWikiPreferences in another space doesn't hold wiki rights.
        assertEquals(List.of(), extract(new DocumentReference("wiki", "Other", "XWikiPreferences")));
    }

    @Test
    void nonPortableRuleIsOpaque() throws Exception
    {
        DocumentReference document = new DocumentReference("wiki", "Space", "Page");
        SecurityRule rule = mock();
        when(rule.getState()).thenReturn(RuleState.DENY);
        when(rule.match(Right.VIEW)).thenReturn(true);
        mockRules(document, rule);

        List<RuleToken> tokens = extract(document);

        assertEquals(1, tokens.size());
        assertEquals(RuleToken.TYPE_OPAQUE, tokens.get(0).getType());
    }

    @Test
    void readerFailureIsOpaque() throws Exception
    {
        DocumentReference document = new DocumentReference("wiki", "Space", "Page");
        when(this.securityEntryReader.read(SecurityReferenceMatcher.of(document)))
            .thenThrow(new AuthorizationException("error", null));

        List<RuleToken> tokens = extract(document);

        assertEquals(1, tokens.size());
        assertEquals(RuleToken.TYPE_OPAQUE, tokens.get(0).getType());
        assertEquals("Failed to read the security rules of [wiki:Space.Page], it will be hidden from Solr search "
            + "results. Root cause: [AuthorizationException: error]", this.logCapture.getMessage(0));
    }
}

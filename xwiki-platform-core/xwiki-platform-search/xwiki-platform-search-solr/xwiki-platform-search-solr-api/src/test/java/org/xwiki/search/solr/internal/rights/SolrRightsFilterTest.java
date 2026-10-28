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

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.search.solr.internal.api.SolrConfiguration;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.internal.SettlementRights;
import org.xwiki.security.settlement.internal.RightTableCodec;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;
import org.xwiki.user.group.GroupException;
import org.xwiki.user.group.GroupManager;
import org.xwiki.user.group.WikiTarget;
import org.xwiki.wiki.descriptor.WikiDescriptorManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link SolrRightsFilter}.
 *
 * @version $Id$
 */
@ComponentTest
class SolrRightsFilterTest
{
    private static final DocumentReference USER = new DocumentReference("xwiki", "XWiki", "User");

    private static final DocumentReference LOCAL_USER = new DocumentReference("sub", "XWiki", "User");

    private static final String RIGHTS = quote(RightTableCodec.encode(SettlementRights.get().getTable()));

    @InjectMockComponents
    private SolrRightsFilter filter;

    @MockComponent
    private SolrConfiguration configuration;

    @MockComponent
    private AuthorizationManager authorizationManager;

    @MockComponent
    private GroupManager groupManager;

    @MockComponent
    private WikiDescriptorManager wikiDescriptorManager;

    @MockComponent
    private SolrRightsMetadataExtractor keys;

    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @BeforeEach
    void beforeEach() throws Exception
    {
        when(this.wikiDescriptorManager.getMainWikiId()).thenReturn("xwiki");
        when(this.wikiDescriptorManager.getAllIds()).thenReturn(List.of("xwiki", "sub"));
        when(this.keys.getWikiKey(any())).then(invocation -> invocation.getArgument(0).toString() + ':');
        when(this.keys.getSubject(any())).then(invocation -> invocation.getArgument(0).toString());
    }

    private static String quote(String value)
    {
        return '\'' + value.replace("\\", "\\\\").replace("'", "\\'") + '\'';
    }

    private static String expected(String user, String groups)
    {
        return "{!xwikirights user=" + quote(user) + " groups=" + quote(groups) + " mainWiki='Wiki xwiki:' rights="
            + RIGHTS + "}";
    }

    @Test
    void isEnabled()
    {
        assertFalse(this.filter.isEnabled());
    }

    @Test
    void guest()
    {
        assertEquals(expected("", "0"), this.filter.getFilterQuery(null));
    }

    @Test
    void superadmin()
    {
        when(this.authorizationManager.isSuperAdmin(USER)).thenReturn(true);

        assertNull(this.filter.getFilterQuery(USER));
    }

    @Test
    void globalUser() throws Exception
    {
        when(this.groupManager.getGroups(USER, List.of("xwiki", "sub"), true)).thenReturn(
            List.of(new DocumentReference("xwiki", "XWiki", "B'"), new DocumentReference("sub", "XWiki", "A")));

        assertEquals(expected("xwiki:XWiki.User", "2,sub:XWiki.A,xwiki:XWiki.B'"), this.filter.getFilterQuery(USER));
    }

    @Test
    void localUser() throws Exception
    {
        when(this.groupManager.getGroups(LOCAL_USER, WikiTarget.ENTITY, true))
            .thenReturn(List.of(new DocumentReference("sub", "XWiki", "A")));

        assertEquals(expected("sub:XWiki.User", "1,sub:XWiki.A"), this.filter.getFilterQuery(LOCAL_USER));
    }

    @Test
    void groupFailure() throws Exception
    {
        when(this.groupManager.getGroups(any(), any(), any(Boolean.class))).thenThrow(new GroupException("error"));

        assertEquals(expected("xwiki:XWiki.User", "0"), this.filter.getFilterQuery(USER));
        assertEquals("Failed to get the groups of [xwiki:XWiki.User] for filtering Solr results, ignoring them. "
            + "Root cause: [error]", this.logCapture.getMessage(0));
    }
}

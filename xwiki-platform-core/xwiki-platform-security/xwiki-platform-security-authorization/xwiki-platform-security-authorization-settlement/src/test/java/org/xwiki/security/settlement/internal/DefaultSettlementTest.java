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
package org.xwiki.security.settlement.internal;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.xwiki.security.settlement.internal.TestRules.ADMIN;
import static org.xwiki.security.settlement.internal.TestRules.CREATOR;
import static org.xwiki.security.settlement.internal.TestRules.DELETE;
import static org.xwiki.security.settlement.internal.TestRules.EDIT;
import static org.xwiki.security.settlement.internal.TestRules.TABLE;
import static org.xwiki.security.settlement.internal.TestRules.VIEW;
import static org.xwiki.security.settlement.internal.TestRules.allow;
import static org.xwiki.security.settlement.internal.TestRules.deny;
import static org.xwiki.security.settlement.internal.TestRules.level;

/**
 * Unit tests for {@link DefaultSettlement}.
 *
 * @version $Id$
 */
class DefaultSettlementTest
{
    private static final String USER = "wiki:XWiki.User";

    private static final String OTHER_USER = "wiki:XWiki.Other";

    private static final String GROUP = "wiki:XWiki.Group";

    private static final String OTHER_GROUP = "wiki:XWiki.OtherGroup";

    private static final String VIEW_RIGHT = "view";

    private static final String EDIT_RIGHT = "edit";

    private final DefaultSettlement<TestRules.Rule, String, String> settlement =
        new DefaultSettlement<>(TestRules.ADAPTER);

    @SafeVarargs
    private SettledAccess settle(List<String> groups, SettlementLevel<TestRules.Rule>... levels)
    {
        return this.settlement.settle(TABLE, USER, groups, List.of(levels), false);
    }

    @Test
    void defaultsWithoutRules()
    {
        SettledAccess access = settle(List.of(), level(LevelType.DOCUMENT), level(LevelType.MAIN_WIKI));

        assertEquals(AccessState.ALLOW, access.get(VIEW));
        assertEquals(AccessState.ALLOW, access.get(EDIT));
        assertEquals(AccessState.DENY, access.get(DELETE));
    }

    @Test
    void denyUndeterminedForForeignLocalUser()
    {
        SettledAccess access = this.settlement.settle(TABLE, USER, List.of(), List.of(level(LevelType.WIKI)), true);

        assertEquals(AccessState.DENY, access.get(VIEW));
    }

    @Test
    void allowImplicitlyDeniesOthers()
    {
        SettlementLevel<TestRules.Rule> doc = level(LevelType.DOCUMENT, allow(VIEW_RIGHT).users(OTHER_USER));

        assertEquals(AccessState.DENY, settle(List.of(), doc).get(VIEW));
        assertEquals(AccessState.ALLOW,
            this.settlement.settle(TABLE, OTHER_USER, List.of(), List.of(doc), false).get(VIEW));
    }

    @Test
    void impliedAllowDoesNotImplicitlyDenyOthers()
    {
        SettledAccess access = settle(List.of(), level(LevelType.DOCUMENT, allow(EDIT_RIGHT).users(OTHER_USER)));

        assertEquals(AccessState.DENY, access.get(EDIT));
        assertEquals(AccessState.ALLOW, access.get(VIEW));
    }

    @Test
    void impliedAllowSuppressesImplicitDeny()
    {
        SettledAccess access = settle(List.of(GROUP), level(LevelType.DOCUMENT, allow(VIEW_RIGHT).users(OTHER_USER),
            allow(EDIT_RIGHT).groups(GROUP)));

        assertEquals(AccessState.ALLOW, access.get(VIEW));
    }

    @Test
    void userBeatsGroup()
    {
        SettledAccess access = settle(List.of(GROUP),
            level(LevelType.DOCUMENT, deny(VIEW_RIGHT).groups(GROUP), allow(VIEW_RIGHT).users(USER)));

        assertEquals(AccessState.ALLOW, access.get(VIEW));
    }

    @Test
    void groupTieIsResolvedByPolicy()
    {
        SettledAccess access = settle(List.of(GROUP, OTHER_GROUP),
            level(LevelType.DOCUMENT, allow(VIEW_RIGHT).groups(GROUP), deny(VIEW_RIGHT).groups(OTHER_GROUP)));

        assertEquals(AccessState.DENY, access.get(VIEW));
    }

    @Test
    void mostSpecificLevelWins()
    {
        SettledAccess access = settle(List.of(GROUP), level(LevelType.DOCUMENT, allow(EDIT_RIGHT).groups(GROUP)),
            level(LevelType.SPACE, deny(VIEW_RIGHT).groups(GROUP)));

        assertEquals(AccessState.ALLOW, access.get(VIEW));
    }

    @Test
    void noOverrideAllowFromLessSpecificLevel()
    {
        SettledAccess access = settle(List.of(GROUP), level(LevelType.DOCUMENT, deny(VIEW_RIGHT).groups(GROUP)),
            level(LevelType.SPACE, allow("admin").groups(GROUP)));

        assertEquals(AccessState.ALLOW, access.get(ADMIN));
        assertEquals(AccessState.ALLOW, access.get(VIEW));
    }

    @Test
    void impliedRightsAreNotTransitive()
    {
        SettledAccess access = settle(List.of(),
            level(LevelType.DOCUMENT, allow("creator").users(USER)), level(LevelType.SPACE,
                deny(VIEW_RIGHT).users(USER)));

        assertEquals(AccessState.ALLOW, access.get(CREATOR));
        assertEquals(AccessState.ALLOW, access.get(DELETE));
        assertEquals(AccessState.DENY, access.get(VIEW));
    }

    @Test
    void ruleOrderWithinLevel()
    {
        // An allow then a deny of edit implies view before the deny makes edit a tie, while a deny then an allow never
        // makes edit allowed.
        SettledAccess allowThenDeny = settle(List.of(GROUP, OTHER_GROUP), level(LevelType.DOCUMENT,
            allow(VIEW_RIGHT).users(OTHER_USER), allow(EDIT_RIGHT).groups(GROUP), deny(EDIT_RIGHT).groups(OTHER_GROUP)));
        SettledAccess denyThenAllow = settle(List.of(GROUP, OTHER_GROUP), level(LevelType.DOCUMENT,
            allow(VIEW_RIGHT).users(OTHER_USER), deny(EDIT_RIGHT).groups(OTHER_GROUP), allow(EDIT_RIGHT).groups(GROUP)));

        assertEquals(AccessState.ALLOW, allowThenDeny.get(VIEW));
        assertEquals(AccessState.DENY, allowThenDeny.get(EDIT));
        assertEquals(AccessState.DENY, denyThenAllow.get(VIEW));
        assertEquals(AccessState.DENY, denyThenAllow.get(EDIT));
    }
}

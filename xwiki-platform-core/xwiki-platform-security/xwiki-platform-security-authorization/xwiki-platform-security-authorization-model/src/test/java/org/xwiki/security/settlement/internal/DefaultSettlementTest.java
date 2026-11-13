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
import org.xwiki.security.authorization.RuleState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.xwiki.security.settlement.internal.TestRules.ADMIN;
import static org.xwiki.security.settlement.internal.TestRules.CREATOR;
import static org.xwiki.security.settlement.internal.TestRules.DELETE;
import static org.xwiki.security.settlement.internal.TestRules.EDIT;
import static org.xwiki.security.settlement.internal.TestRules.TABLE;
import static org.xwiki.security.settlement.internal.TestRules.VIEW;
import static org.xwiki.security.settlement.internal.TestRules.allow;
import static org.xwiki.security.settlement.internal.TestRules.deny;
import static org.xwiki.security.settlement.internal.TestRules.groups;
import static org.xwiki.security.settlement.internal.TestRules.level;
import static org.xwiki.security.settlement.internal.TestRules.user;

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

    private final DefaultSettlement settlement = new DefaultSettlement();

    @SafeVarargs
    private SettledAccess settle(List<String> groups, SettlementLevel... levels)
    {
        return this.settlement.settle(TABLE, user(USER), groups(groups), List.of(levels), false);
    }

    @Test
    void defaultsWithoutRules()
    {
        SettledAccess access = settle(List.of(), level(LevelType.DOCUMENT), level(LevelType.MAIN_WIKI));

        assertEquals(RuleState.ALLOW, access.get(VIEW));
        assertEquals(RuleState.ALLOW, access.get(EDIT));
        assertEquals(RuleState.DENY, access.get(DELETE));
    }

    @Test
    void denyUndeterminedForForeignLocalUser()
    {
        SettledAccess access =
            this.settlement.settle(TABLE, user(USER), List.of(), List.of(level(LevelType.WIKI)), true);

        assertEquals(RuleState.DENY, access.get(VIEW));
    }

    @Test
    void allowImplicitlyDeniesOthers()
    {
        SettlementLevel doc = level(LevelType.DOCUMENT, allow(VIEW_RIGHT).users(OTHER_USER));

        assertEquals(RuleState.DENY, settle(List.of(), doc).get(VIEW));
        assertEquals(RuleState.ALLOW,
            this.settlement.settle(TABLE, user(OTHER_USER), List.of(), List.of(doc), false).get(VIEW));
    }

    @Test
    void impliedAllowDoesNotImplicitlyDenyOthers()
    {
        SettledAccess access = settle(List.of(), level(LevelType.DOCUMENT, allow(EDIT_RIGHT).users(OTHER_USER)));

        assertEquals(RuleState.DENY, access.get(EDIT));
        assertEquals(RuleState.ALLOW, access.get(VIEW));
    }

    @Test
    void impliedAllowSuppressesImplicitDeny()
    {
        SettledAccess access = settle(List.of(GROUP), level(LevelType.DOCUMENT, allow(VIEW_RIGHT).users(OTHER_USER),
            allow(EDIT_RIGHT).groups(GROUP)));

        assertEquals(RuleState.ALLOW, access.get(VIEW));
    }

    @Test
    void userBeatsGroup()
    {
        SettledAccess access = settle(List.of(GROUP),
            level(LevelType.DOCUMENT, deny(VIEW_RIGHT).groups(GROUP), allow(VIEW_RIGHT).users(USER)));

        assertEquals(RuleState.ALLOW, access.get(VIEW));
    }

    @Test
    void groupTieIsResolvedByPolicy()
    {
        SettledAccess access = settle(List.of(GROUP, OTHER_GROUP),
            level(LevelType.DOCUMENT, allow(VIEW_RIGHT).groups(GROUP), deny(VIEW_RIGHT).groups(OTHER_GROUP)));

        assertEquals(RuleState.DENY, access.get(VIEW));
    }

    @Test
    void mostSpecificLevelWins()
    {
        SettledAccess access = settle(List.of(GROUP), level(LevelType.DOCUMENT, allow(EDIT_RIGHT).groups(GROUP)),
            level(LevelType.SPACE, deny(VIEW_RIGHT).groups(GROUP)));

        assertEquals(RuleState.ALLOW, access.get(VIEW));
    }

    @Test
    void noOverrideAllowFromLessSpecificLevel()
    {
        SettledAccess access = settle(List.of(GROUP), level(LevelType.DOCUMENT, deny(VIEW_RIGHT).groups(GROUP)),
            level(LevelType.SPACE, allow("admin").groups(GROUP)));

        assertEquals(RuleState.ALLOW, access.get(ADMIN));
        assertEquals(RuleState.ALLOW, access.get(VIEW));
    }

    @Test
    void impliedRightsAreNotTransitive()
    {
        SettledAccess access = settle(List.of(),
            level(LevelType.DOCUMENT, allow("creator").users(USER)), level(LevelType.SPACE,
                deny(VIEW_RIGHT).users(USER)));

        assertEquals(RuleState.ALLOW, access.get(CREATOR));
        assertEquals(RuleState.ALLOW, access.get(DELETE));
        assertEquals(RuleState.DENY, access.get(VIEW));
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

        assertEquals(RuleState.ALLOW, allowThenDeny.get(VIEW));
        assertEquals(RuleState.DENY, allowThenDeny.get(EDIT));
        assertEquals(RuleState.DENY, denyThenAllow.get(VIEW));
        assertEquals(RuleState.DENY, denyThenAllow.get(EDIT));
    }
}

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

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.xwiki.security.authorization.RuleState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.xwiki.security.settlement.internal.TestRules.ADMIN;
import static org.xwiki.security.settlement.internal.TestRules.TABLE;
import static org.xwiki.security.settlement.internal.TestRules.VIEW;
import static org.xwiki.security.settlement.internal.TestRules.allow;
import static org.xwiki.security.settlement.internal.TestRules.deny;
import static org.xwiki.security.settlement.internal.TestRules.document;
import static org.xwiki.security.settlement.internal.TestRules.groups;
import static org.xwiki.security.settlement.internal.TestRules.level;
import static org.xwiki.security.settlement.internal.TestRules.listing;
import static org.xwiki.security.settlement.internal.TestRules.user;

/**
 * Validates that rules listing the groups they match
 * ({@link org.xwiki.security.authorization.GroupListingSecurityRule}) settle the same access as rules matched one
 * group at a time.
 *
 * @version $Id$
 */
class GroupListingTest
{
    private static final String USER = "wiki:XWiki.User";

    private static final String GROUP_A = "wiki:XWiki.XWikiAllGroup";

    private static final String GROUP_B = "wiki:XWiki.GroupB";

    private static final String OTHER_GROUP = "wiki:XWiki.Other";

    private static final String VIEW_RIGHT = "view";

    private static final String ADMIN_RIGHT = "admin";

    /**
     * The groups of the user: more than any rule lists, so that the listed groups are used.
     */
    private static final List<String> GROUPS = new ArrayList<>(List.of(GROUP_A, GROUP_B));

    static {
        for (int i = 0; i < 10; i++) {
            GROUPS.add("wiki:XWiki.Member" + i);
        }
    }

    private static SettledAccess settle(AbstractSettlement settlement, SettlementLevel... levels)
    {
        return settlement.settle(TABLE, user(USER), groups(GROUPS), List.of(levels), false);
    }

    private static void assertSameAccess(AbstractSettlement settlement, SettlementLevel... levels)
    {
        SettledAccess expected = settle(settlement, levels);
        SettledAccess actual = settle(settlement, Stream.of(levels).map(TestRules::listing)
            .toArray(SettlementLevel[]::new));
        for (int right = 0; right < TABLE.size(); right++) {
            assertEquals(expected.get(right), actual.get(right), TABLE.get(right).getName());
        }
    }

    @Test
    void defaultSettlement()
    {
        AbstractSettlement settlement = new DefaultSettlement();

        assertSameAccess(settlement, level(LevelType.DOCUMENT, allow(VIEW_RIGHT).groups(OTHER_GROUP)));
        assertSameAccess(settlement, level(LevelType.DOCUMENT, allow(VIEW_RIGHT).groups(OTHER_GROUP, GROUP_B)));
        assertSameAccess(settlement,
            level(LevelType.DOCUMENT, deny(VIEW_RIGHT).groups(GROUP_A), allow(VIEW_RIGHT).groups(GROUP_B)),
            level(LevelType.SPACE, allow(ADMIN_RIGHT).groups(OTHER_GROUP)));
        assertSameAccess(settlement, level(LevelType.SPACE, allow(ADMIN_RIGHT).groups(GROUP_B, GROUP_A)));
    }

    @Test
    void prioritizingSettlementTakesThePriorityOfTheFirstMatchingGroup()
    {
        AbstractSettlement settlement = new PrioritizingSettlement();

        // The deny matches XWikiAllGroup first among the groups of the user, although the rule lists GroupB first: it
        // has the same (lowest) priority as the allow, so the tie resolution policy of admin (allow) decides. With the
        // priority of GroupB, the deny would win.
        SettlementLevel level =
            level(LevelType.SPACE, allow(ADMIN_RIGHT).groups(GROUP_A), deny(ADMIN_RIGHT).groups(GROUP_B, GROUP_A));
        assertSameAccess(settlement, level);
        assertEquals(RuleState.ALLOW, settle(settlement, listing(level)).get(ADMIN));

        assertSameAccess(settlement, level(LevelType.DOCUMENT, allow(VIEW_RIGHT).groups(OTHER_GROUP)));
        assertEquals(RuleState.ALLOW,
            settle(settlement, listing(level(LevelType.DOCUMENT, deny(VIEW_RIGHT).groups(OTHER_GROUP)))).get(VIEW));
    }

    @Test
    void prioritizingSettlementPrefersOtherGroupsToTheGroupOfAllUsers()
    {
        SettlementLevel level =
            level(LevelType.DOCUMENT, deny(VIEW_RIGHT).groups(GROUP_A), allow(VIEW_RIGHT).groups(GROUP_B));

        assertEquals(RuleState.ALLOW, settle(new PrioritizingSettlement(), level).get(VIEW));
        // The default settlement resolves the conflict with the tie resolution policy of view (deny).
        assertEquals(RuleState.DENY, settle(new DefaultSettlement(), level).get(VIEW));
    }

    @Test
    void settlementGroups()
    {
        SettlementGroups groups = new SettlementGroups(groups(List.of(GROUP_A, GROUP_B, GROUP_A)));

        assertEquals(3, groups.size());
        assertEquals(0, groups.indexOf(document(GROUP_A)));
        assertEquals(1, groups.indexOf(document(GROUP_B)));
        assertEquals(-1, groups.indexOf(document(OTHER_GROUP)));
        assertEquals(document(GROUP_B), groups.get(1).getOriginalReference());
        assertNull(AbstractSettlement.getMatchingGroup(allow(VIEW_RIGHT).groups(OTHER_GROUP).listing(),
            new SettlementGroups(groups(GROUPS))));
    }
}

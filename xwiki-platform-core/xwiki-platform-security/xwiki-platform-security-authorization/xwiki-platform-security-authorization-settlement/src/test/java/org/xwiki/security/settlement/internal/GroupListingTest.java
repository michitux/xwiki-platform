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
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.xwiki.security.settlement.internal.TestRules.ADMIN;
import static org.xwiki.security.settlement.internal.TestRules.TABLE;
import static org.xwiki.security.settlement.internal.TestRules.VIEW;
import static org.xwiki.security.settlement.internal.TestRules.allow;
import static org.xwiki.security.settlement.internal.TestRules.deny;
import static org.xwiki.security.settlement.internal.TestRules.level;

/**
 * Validates that rules listing the groups they match (see {@link RuleAdapter#getGroupKeys(Object)}) settle the same
 * access as rules matched one group at a time.
 *
 * @version $Id$
 */
class GroupListingTest
{
    private static final String USER = "wiki:XWiki.User";

    private static final String GROUP_A = "wiki:XWiki.GroupA";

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

    @SafeVarargs
    private static void assertSameAccess(Function<RuleAdapter<TestRules.Rule, String, String>,
        AbstractSettlement<TestRules.Rule, String, String>> settlement, SettlementLevel<TestRules.Rule>... levels)
    {
        SettledAccess expected =
            settlement.apply(TestRules.ADAPTER).settle(TABLE, USER, GROUPS, List.of(levels), false);
        SettledAccess actual =
            settlement.apply(TestRules.LISTING_ADAPTER).settle(TABLE, USER, GROUPS, List.of(levels), false);
        for (int right = 0; right < TABLE.size(); right++) {
            assertEquals(expected.get(right), actual.get(right), TABLE.getName(right));
        }
    }

    @Test
    void defaultSettlement()
    {
        Function<RuleAdapter<TestRules.Rule, String, String>, AbstractSettlement<TestRules.Rule, String, String>>
            settlement = DefaultSettlement::new;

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
        Map<String, Integer> priorities = Map.of(GROUP_A, 0, GROUP_B, 1);
        Function<RuleAdapter<TestRules.Rule, String, String>, AbstractSettlement<TestRules.Rule, String, String>>
            settlement = adapter -> new PrioritizingSettlement<>(adapter, group -> priorities.getOrDefault(group, 0));

        // The deny matches GroupA first among the groups of the user, although the rule lists GroupB first: it has
        // the same priority as the allow, so the tie resolution policy of admin (allow) decides. With the priority of
        // GroupB, the deny would win.
        SettlementLevel<TestRules.Rule> level =
            level(LevelType.SPACE, allow(ADMIN_RIGHT).groups(GROUP_A), deny(ADMIN_RIGHT).groups(GROUP_B, GROUP_A));
        assertSameAccess(settlement, level);
        assertEquals(AccessState.ALLOW, settlement.apply(TestRules.LISTING_ADAPTER)
            .settle(TABLE, USER, GROUPS, List.of(level), false).get(ADMIN));

        assertSameAccess(settlement, level(LevelType.DOCUMENT, allow(VIEW_RIGHT).groups(OTHER_GROUP)));
        assertEquals(AccessState.ALLOW, settlement.apply(TestRules.LISTING_ADAPTER).settle(TABLE, USER, GROUPS,
            List.of(level(LevelType.DOCUMENT, deny(VIEW_RIGHT).groups(OTHER_GROUP))), false).get(VIEW));
    }

    @Test
    void userGroups()
    {
        UserGroups<String> groups = new UserGroups<>(List.of(GROUP_A, GROUP_B, GROUP_A), Function.identity());

        assertEquals(3, groups.size());
        assertEquals(0, groups.indexOf(GROUP_A));
        assertEquals(1, groups.indexOf(GROUP_B));
        assertEquals(-1, groups.indexOf(OTHER_GROUP));
        assertEquals(GROUP_B, groups.get(1));
        assertNull(new DefaultSettlement<>(TestRules.LISTING_ADAPTER).getMatchingGroup(
            allow(VIEW_RIGHT).groups(OTHER_GROUP), new UserGroups<>(GROUPS, Function.identity())));
    }
}

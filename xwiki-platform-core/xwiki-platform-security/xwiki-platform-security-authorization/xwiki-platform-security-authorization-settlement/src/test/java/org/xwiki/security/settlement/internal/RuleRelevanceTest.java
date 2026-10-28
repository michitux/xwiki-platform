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
import static org.xwiki.security.settlement.internal.TestRules.TABLE;
import static org.xwiki.security.settlement.internal.TestRules.VIEW;
import static org.xwiki.security.settlement.internal.TestRules.allow;
import static org.xwiki.security.settlement.internal.TestRules.deny;

/**
 * Unit tests for {@link RuleRelevance}.
 *
 * @version $Id$
 */
class RuleRelevanceTest
{
    private static final String USER = "wiki:XWiki.User";

    private final RuleRelevance relevance = new RuleRelevance(TABLE, 1L << VIEW);

    private List<TestRules.Rule> filter(LevelType level, TestRules.Rule... rules)
    {
        return this.relevance.filter(TestRules.ADAPTER, TABLE.getEnabledRights(level), List.of(rules));
    }

    @Test
    void keepRulesMatchingTheEvaluatedRight()
    {
        TestRules.Rule viewAllow = allow("view").users(USER);
        TestRules.Rule viewDeny = deny("view", "edit").users(USER);

        assertEquals(List.of(viewAllow, viewDeny), filter(LevelType.DOCUMENT, viewAllow, viewDeny));
    }

    @Test
    void dropCreatorRule()
    {
        // creator implies delete, which implies view, but implication isn't transitive.
        assertEquals(List.of(), filter(LevelType.DOCUMENT, allow("creator").users(USER)));
    }

    @Test
    void keepAllowOfImplyingRight()
    {
        TestRules.Rule editAllow = allow("edit").users(USER);

        assertEquals(List.of(editAllow), filter(LevelType.DOCUMENT, editAllow));
    }

    @Test
    void keepDenyOfImplyingRightOnlyWithAnAllow()
    {
        TestRules.Rule editDeny = deny("edit").users(USER);
        TestRules.Rule editAllow = allow("edit").groups("wiki:XWiki.Group");

        assertEquals(List.of(), filter(LevelType.DOCUMENT, editDeny));
        assertEquals(List.of(editDeny, editAllow), filter(LevelType.DOCUMENT, editDeny, editAllow));
    }

    @Test
    void ignoreRightsDisabledAtTheLevel()
    {
        // admin isn't enabled on documents.
        assertEquals(List.of(), filter(LevelType.DOCUMENT, allow("admin").users(USER)));

        TestRules.Rule adminAllow = allow("admin").users(USER);
        assertEquals(List.of(adminAllow), filter(LevelType.SPACE, adminAllow));
    }
}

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
package org.xwiki.search.solr.internal.rightsfilter.contract;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SimplePortableSecurityRule;
import org.xwiki.security.settlement.internal.LevelType;
import org.xwiki.security.settlement.internal.RightTable;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Validates {@link RuleRelevance}.
 *
 * @version $Id$
 */
class RuleRelevanceTest
{
    private static final RightTable TABLE = new RightTable(Right.values());

    private static final Set<DocumentReference> USER = Set.of(new DocumentReference("xwiki", "XWiki", "User"));

    private static final Set<DocumentReference> GROUP = Set.of(new DocumentReference("xwiki", "XWiki", "Group"));

    private final RuleRelevance relevance = new RuleRelevance(TABLE);

    private List<SecurityRule> filter(LevelType level, SecurityRule... rules)
    {
        return this.relevance.filter(TABLE.getEnabledRights(level), List.of(rules));
    }

    private static SecurityRule rule(RuleState state, Set<DocumentReference> users, Set<DocumentReference> groups,
        String... rights)
    {
        return new SimplePortableSecurityRule(state, List.of(rights), users, groups);
    }

    @Test
    void keepRulesMatchingView()
    {
        SecurityRule viewAllow = rule(RuleState.ALLOW, USER, null, "view");
        SecurityRule viewDeny = rule(RuleState.DENY, USER, null, "view", "edit");

        assertEquals(List.of(viewAllow, viewDeny), filter(LevelType.DOCUMENT, viewAllow, viewDeny));
    }

    @Test
    void dropCreatorRule()
    {
        // creator implies delete, which implies view: creator can change view, but rarely, and only to allow it.
        assertEquals(List.of(), filter(LevelType.DOCUMENT, rule(RuleState.ALLOW, USER, null, "creator")));
    }

    @Test
    void keepAllowOfImplyingRight()
    {
        SecurityRule editAllow = rule(RuleState.ALLOW, USER, null, "edit");

        assertEquals(List.of(editAllow), filter(LevelType.DOCUMENT, editAllow));
    }

    @Test
    void keepDenyOfImplyingRightOnlyWithAnAllow()
    {
        SecurityRule editDeny = rule(RuleState.DENY, USER, null, "edit");
        SecurityRule editAllow = rule(RuleState.ALLOW, null, GROUP, "edit");

        assertEquals(List.of(), filter(LevelType.DOCUMENT, editDeny));
        assertEquals(List.of(editDeny, editAllow), filter(LevelType.DOCUMENT, editDeny, editAllow));
    }

    @Test
    void ignoreRightsDisabledAtTheLevel()
    {
        // admin isn't enabled on documents.
        SecurityRule adminAllow = rule(RuleState.ALLOW, USER, null, "admin");

        assertEquals(List.of(), filter(LevelType.DOCUMENT, adminAllow));
        assertEquals(List.of(adminAllow), filter(LevelType.SPACE, adminAllow));
    }

    @Test
    void withoutView()
    {
        RuleRelevance withoutView = new RuleRelevance(new RightTable(List.of(Right.EDIT)));

        assertEquals(List.of(), withoutView.filter(1L, List.of(rule(RuleState.ALLOW, USER, null, "edit"))));
    }
}

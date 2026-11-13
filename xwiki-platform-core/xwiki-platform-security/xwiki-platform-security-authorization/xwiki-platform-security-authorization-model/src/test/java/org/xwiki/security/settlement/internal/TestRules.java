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

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.authorization.GroupListingSecurityRule;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;

/**
 * Rules, rights and references for the settlement tests.
 *
 * @version $Id$
 */
final class TestRules
{
    static final SecurityReference MAIN_WIKI = new SecurityReference(new WikiReference("wiki"));

    static final RightTable TABLE =
        new RightTable(List.of(Right.VIEW, Right.EDIT, Right.DELETE, Right.CREATOR, Right.ADMIN));

    static final int VIEW = 0;

    static final int EDIT = 1;

    static final int DELETE = 2;

    static final int CREATOR = 3;

    static final int ADMIN = 4;

    /**
     * A rule matching rights by name and users and groups by reference, which doesn't list its groups.
     */
    static class Rule implements SecurityRule
    {
        final RuleState state;

        final Set<String> rights;

        final Set<DocumentReference> users = new HashSet<>();

        final Set<DocumentReference> groups = new LinkedHashSet<>();

        Rule(RuleState state, String... rights)
        {
            this.state = state;
            this.rights = new HashSet<>(Arrays.asList(rights));
        }

        Rule users(String... users)
        {
            Arrays.stream(users).map(TestRules::document).forEach(this.users::add);
            return this;
        }

        Rule groups(String... groups)
        {
            Arrays.stream(groups).map(TestRules::document).forEach(this.groups::add);
            return this;
        }

        /**
         * @return the same rule, listing its groups
         */
        ListingRule listing()
        {
            return new ListingRule(this);
        }

        @Override
        public boolean match(Right right)
        {
            return this.rights.contains(right.getName());
        }

        @Override
        public boolean match(GroupSecurityReference group)
        {
            return this.groups.contains(group.getOriginalReference());
        }

        @Override
        public boolean match(UserSecurityReference user)
        {
            return this.users.contains(user.getOriginalReference());
        }

        @Override
        public RuleState getState()
        {
            return this.state;
        }
    }

    /**
     * A {@link Rule} listing its groups.
     */
    static final class ListingRule extends Rule implements GroupListingSecurityRule
    {
        ListingRule(Rule rule)
        {
            super(rule.state, rule.rights.toArray(new String[0]));
            this.users.addAll(rule.users);
            this.groups.addAll(rule.groups);
        }

        @Override
        public Collection<DocumentReference> getGroups()
        {
            return this.groups;
        }
    }

    private TestRules()
    {
    }

    /**
     * @param reference a document reference of the form {@code wiki:Space.Page}
     * @return the reference
     */
    static DocumentReference document(String reference)
    {
        String[] wikiAndDocument = reference.split(":");
        String[] spaceAndPage = wikiAndDocument[1].split("\\.");
        return new DocumentReference(wikiAndDocument[0], spaceAndPage[0], spaceAndPage[1]);
    }

    static UserSecurityReference user(String reference)
    {
        return new UserSecurityReference(document(reference), MAIN_WIKI);
    }

    static List<GroupSecurityReference> groups(List<String> references)
    {
        return references.stream().map(reference -> new GroupSecurityReference(document(reference), MAIN_WIKI))
            .toList();
    }

    static Rule allow(String... rights)
    {
        return new Rule(RuleState.ALLOW, rights);
    }

    static Rule deny(String... rights)
    {
        return new Rule(RuleState.DENY, rights);
    }

    static SettlementLevel level(LevelType type, SecurityRule... rules)
    {
        return new SettlementLevel(TABLE.getEnabledRights(type), List.of(rules));
    }

    /**
     * @param level a level
     * @return the same level, with rules listing their groups
     */
    static SettlementLevel listing(SettlementLevel level)
    {
        return new SettlementLevel(level.getEnabledRights(),
            level.getRules().stream().map(rule -> ((Rule) rule).listing()).toList());
    }
}

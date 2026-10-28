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
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A right table similar to XWiki's standard rights and a simple rule representation for testing the settlement.
 *
 * @version $Id$
 */
final class TestRules
{
    static final RightTable TABLE;

    static final int VIEW;

    static final int EDIT;

    static final int DELETE;

    static final int CREATOR;

    static final int ADMIN;

    static final RuleAdapter<Rule, String, String> ADAPTER = new Adapter(false);

    /**
     * The same adapter, letting the rules list the groups they match.
     */
    static final RuleAdapter<Rule, String, String> LISTING_ADAPTER = new Adapter(true);

    static {
        Set<LevelType> all = EnumSet.allOf(LevelType.class);
        RightTable.Builder builder = new RightTable.Builder();
        VIEW = builder.add("view", AccessState.ALLOW, AccessState.DENY, true, all);
        EDIT = builder.add("edit", AccessState.ALLOW, AccessState.DENY, true, all);
        DELETE = builder.add("delete", AccessState.DENY, AccessState.DENY, true, all);
        CREATOR = builder.add("creator", AccessState.DENY, AccessState.ALLOW, false, EnumSet.of(LevelType.DOCUMENT));
        ADMIN = builder.add("admin", AccessState.DENY, AccessState.ALLOW, false,
            EnumSet.of(LevelType.MAIN_WIKI, LevelType.WIKI, LevelType.SPACE));
        builder.setImpliedRights(EDIT, 1L << VIEW);
        builder.setImpliedRights(DELETE, 1L << VIEW);
        builder.setImpliedRights(CREATOR, 1L << DELETE);
        builder.setImpliedRights(ADMIN, (1L << VIEW) | (1L << EDIT) | (1L << DELETE));
        TABLE = builder.build();
    }

    /**
     * Matches the rules by name.
     */
    private static final class Adapter implements RuleAdapter<Rule, String, String>
    {
        private final boolean listGroups;

        Adapter(boolean listGroups)
        {
            this.listGroups = listGroups;
        }

        @Override
        public AccessState getState(Rule rule)
        {
            return rule.state;
        }

        @Override
        public boolean matchRight(Rule rule, int right)
        {
            return rule.rights.contains(TABLE.getName(right));
        }

        @Override
        public boolean matchUser(Rule rule, String user)
        {
            return rule.users.contains(user);
        }

        @Override
        public boolean matchGroup(Rule rule, String group)
        {
            return rule.groups.contains(group);
        }

        @Override
        public Collection<?> getGroupKeys(Rule rule)
        {
            return this.listGroups ? rule.groups : null;
        }
    }

    /**
     * A rule matching rights, users and groups by name.
     */
    static final class Rule
    {
        final AccessState state;

        final Set<String> rights;

        final Set<String> users = new HashSet<>();

        final Set<String> groups = new LinkedHashSet<>();

        Rule(AccessState state, String... rights)
        {
            this.state = state;
            this.rights = new HashSet<>(Arrays.asList(rights));
        }

        Rule users(String... users)
        {
            this.users.addAll(Arrays.asList(users));
            return this;
        }

        Rule groups(String... groups)
        {
            this.groups.addAll(Arrays.asList(groups));
            return this;
        }
    }

    private TestRules()
    {
    }

    static Rule allow(String... rights)
    {
        return new Rule(AccessState.ALLOW, rights);
    }

    static Rule deny(String... rights)
    {
        return new Rule(AccessState.DENY, rights);
    }

    static SettlementLevel<Rule> level(LevelType type, Rule... rules)
    {
        return new SettlementLevel<>(TABLE.getEnabledRights(type), List.of(rules));
    }
}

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
package org.xwiki.security.authorization;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.UserSecurityReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Validates {@link SimplePortableSecurityRule} and the default methods of {@link SecurityRule} and
 * {@link RightDescription}.
 *
 * @version $Id$
 */
class SimplePortableSecurityRuleTest
{
    private static final SecurityReference MAIN_WIKI = new SecurityReference(new WikiReference("xwiki"));

    private static final DocumentReference USER = new DocumentReference("xwiki", "XWiki", "User");

    private static final DocumentReference GROUP = new DocumentReference("xwiki", "XWiki", "Group");

    /**
     * A right that isn't registered.
     */
    private static final RightDescription CUSTOM = new RightDescription()
    {
        @Override
        public String getName()
        {
            return "custom";
        }

        @Override
        public RuleState getDefaultState()
        {
            return RuleState.DENY;
        }

        @Override
        public RuleState getTieResolutionPolicy()
        {
            return RuleState.DENY;
        }

        @Override
        public boolean getInheritanceOverridePolicy()
        {
            return true;
        }

        @Override
        public Set<Right> getImpliedRights()
        {
            return null;
        }

        @Override
        public Set<EntityType> getTargetedEntityType()
        {
            return null;
        }

        @Override
        public boolean isReadOnly()
        {
            return true;
        }
    };

    @Test
    void matches()
    {
        SimplePortableSecurityRule rule = new SimplePortableSecurityRule(RuleState.ALLOW, List.of("view", "custom"),
            Arrays.asList(USER, null), List.of(GROUP));

        assertTrue(rule.match(Right.VIEW));
        assertFalse(rule.match(Right.EDIT));
        assertTrue(rule.match(CUSTOM));
        assertTrue(rule.match((RightDescription) Right.VIEW));
        assertTrue(rule.match(new UserSecurityReference(USER, MAIN_WIKI)));
        // The guest user.
        assertTrue(rule.match(new UserSecurityReference(null, MAIN_WIKI)));
        // A group is also matched as a user, when the access of the group itself is settled.
        assertTrue(rule.match(new UserSecurityReference(GROUP, MAIN_WIKI)));
        assertTrue(rule.match(new GroupSecurityReference(GROUP, MAIN_WIKI)));
        assertFalse(rule.match(new GroupSecurityReference(USER, MAIN_WIKI)));
        assertEquals(RuleState.ALLOW, rule.getState());
        assertEquals(Set.of("view", "custom"), rule.getRights());
        assertEquals(Set.of(GROUP), rule.getGroups());
        assertTrue(rule.getUsers().contains(null));
    }

    @Test
    void withoutUsersOrGroups()
    {
        SimplePortableSecurityRule rule = new SimplePortableSecurityRule(RuleState.DENY, List.of("view"), null, null);

        assertFalse(rule.match(new UserSecurityReference(null, MAIN_WIKI)));
        assertFalse(rule.match(new UserSecurityReference(USER, MAIN_WIKI)));
        assertTrue(rule.getUsers().isEmpty());
        assertTrue(rule.getGroups().isEmpty());
    }

    @Test
    void equalsAndHashCode()
    {
        SimplePortableSecurityRule rule =
            new SimplePortableSecurityRule(RuleState.DENY, List.of("view"), List.of(USER), List.of());
        SimplePortableSecurityRule same =
            new SimplePortableSecurityRule(RuleState.DENY, Set.of("view"), Set.of(USER), null);

        assertEquals(rule, same);
        assertEquals(rule.hashCode(), same.hashCode());
        assertEquals(rule, rule);
        assertNotEquals(rule, new SimplePortableSecurityRule(RuleState.ALLOW, List.of("view"), List.of(USER), null));
        assertNotEquals(rule, null);
        assertEquals("SimplePortableSecurityRule[state=DENY, rights=[view], users=[" + USER + "], groups=[]]",
            rule.toString());
    }

    @Test
    void defaultMatchOfRightDescriptions()
    {
        SecurityRule rule = new SecurityRule()
        {
            @Override
            public boolean match(Right right)
            {
                return right == Right.VIEW;
            }

            @Override
            public boolean match(GroupSecurityReference group)
            {
                return false;
            }

            @Override
            public boolean match(UserSecurityReference user)
            {
                return false;
            }

            @Override
            public RuleState getState()
            {
                return RuleState.ALLOW;
            }
        };

        assertTrue(rule.match((RightDescription) Right.VIEW));
        assertFalse(rule.match(CUSTOM));
    }

    @Test
    void defaultImpliedRightDescriptions()
    {
        assertTrue(CUSTOM.getImpliedRightDescriptions().isEmpty());
        assertEquals(Set.of(Right.VIEW), Right.EDIT.getImpliedRightDescriptions());
    }
}

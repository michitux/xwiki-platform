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
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.RuleState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.xwiki.security.settlement.internal.TestRules.MAIN_WIKI;
import static org.xwiki.security.settlement.internal.TestRules.document;

/**
 * Validates {@link RightTable} and {@link LevelType}.
 *
 * @version $Id$
 */
class RightTableTest
{
    /**
     * A right that isn't registered as a {@link Right}, like the rights the Solr search core receives.
     */
    private record Description(String name, Set<RightDescription> implied, Set<EntityType> targets)
        implements RightDescription
    {
        @Override
        public String getName()
        {
            return this.name;
        }

        @Override
        public RuleState getDefaultState()
        {
            return RuleState.DENY;
        }

        @Override
        public RuleState getTieResolutionPolicy()
        {
            return RuleState.ALLOW;
        }

        @Override
        public boolean getInheritanceOverridePolicy()
        {
            return false;
        }

        @Override
        public Set<Right> getImpliedRights()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Set<RightDescription> getImpliedRightDescriptions()
        {
            return this.implied;
        }

        @Override
        public Set<EntityType> getTargetedEntityType()
        {
            return this.targets;
        }

        @Override
        public boolean isReadOnly()
        {
            return true;
        }
    }

    @Test
    void registeredRights()
    {
        RightTable table = new RightTable(List.of(Right.VIEW, Right.CREATOR, Right.ADMIN, Right.PROGRAM));

        assertEquals(4, table.size());
        assertEquals(2, table.indexOf("admin"));
        assertEquals(-1, table.indexOf("edit"));
        assertEquals(0b1111, table.getAllRights());
        assertEquals(Right.ADMIN, table.get(2));
        assertEquals(RuleState.DENY, table.getDefaultState(2));
        assertEquals(RuleState.ALLOW, table.getTieResolutionPolicy(2));
        assertFalse(table.getInheritanceOverridePolicy(2));
        // Implications of rights that aren't in the table are ignored.
        assertEquals(0, table.getImpliedRights(1));
        assertEquals(0b0001, table.getImpliedRights(2));
        assertEquals(0b0101, table.getImpliedRights(3));
        // Admin is enabled on wikis, so also on the main wiki; programming only on the main wiki.
        assertEquals(0b1101, table.getEnabledRights(LevelType.MAIN_WIKI));
        assertEquals(0b0101, table.getEnabledRights(LevelType.WIKI));
        assertEquals(0b0101, table.getEnabledRights(LevelType.SPACE));
        assertEquals(0b0011, table.getEnabledRights(LevelType.DOCUMENT));
    }

    @Test
    void unregisteredRights()
    {
        Description view = new Description("view", Set.of(), Set.of(EntityType.DOCUMENT));
        Description custom = new Description("custom", Set.of(view), Set.of(EntityType.SPACE, EntityType.ATTACHMENT));
        RightTable table = new RightTable(List.of(view, custom));

        assertEquals(0b01, table.getImpliedRights(1));
        assertEquals(0b10, table.getEnabledRights(LevelType.SPACE));
        assertEquals(0, table.getEnabledRights(LevelType.MAIN_WIKI));
        assertEquals(RuleState.ALLOW, table.getTieResolutionPolicy(1));
    }

    @Test
    void invalidTables()
    {
        List<Right> duplicate = List.of(Right.VIEW, Right.VIEW);
        assertThrows(IllegalArgumentException.class, () -> new RightTable(duplicate));

        List<Description> tooMany = new java.util.ArrayList<>();
        for (int i = 0; i <= RightTable.MAX_SIZE; i++) {
            tooMany.add(new Description("right" + i, Set.of(), null));
        }
        assertThrows(IllegalArgumentException.class, () -> new RightTable(tooMany));
        assertEquals(-1L, new RightTable(tooMany.subList(0, RightTable.MAX_SIZE)).getAllRights());
    }

    @Test
    void levelTypes()
    {
        SecurityReference subWiki = new SecurityReference(new WikiReference("sub"), MAIN_WIKI);
        SecurityReference space = new SecurityReference(new SpaceReference("sub", "Space"), MAIN_WIKI);

        assertEquals(LevelType.MAIN_WIKI, LevelType.of(MAIN_WIKI));
        assertEquals(LevelType.WIKI, LevelType.of(subWiki));
        assertEquals(LevelType.SPACE, LevelType.of(space));
        assertEquals(LevelType.DOCUMENT,
            LevelType.of(new SecurityReference(new DocumentReference("sub", "Space", "Page"), MAIN_WIKI)));
        assertNull(LevelType.of(EntityType.OBJECT));
        assertNull(LevelType.of((EntityType) null));
    }

    @Test
    void denyUndetermined()
    {
        UserSecurityReference localUser = new UserSecurityReference(document("sub:XWiki.User"), MAIN_WIKI);
        UserSecurityReference globalUser = new UserSecurityReference(document("wiki:XWiki.User"), MAIN_WIKI);
        UserSecurityReference guest = new UserSecurityReference(null, MAIN_WIKI);

        assertTrue(AbstractSettlement.isDenyUndetermined(localUser, new WikiReference("other")));
        assertTrue(AbstractSettlement.isDenyUndetermined(localUser, MAIN_WIKI));
        assertFalse(AbstractSettlement.isDenyUndetermined(localUser, new DocumentReference("sub", "Space", "Page")));
        assertFalse(AbstractSettlement.isDenyUndetermined(localUser, null));
        assertFalse(AbstractSettlement.isDenyUndetermined(globalUser, new WikiReference("other")));
        assertFalse(AbstractSettlement.isDenyUndetermined(guest, new WikiReference("other")));
    }
}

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

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.xwiki.model.EntityType;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.settlement.internal.LevelType;
import org.xwiki.security.settlement.internal.RightTable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Validates {@link RightsTableCodec}, {@link ClauseRight} and {@link ViewRights}.
 *
 * @version $Id$
 */
class RightsTableCodecTest
{
    @Test
    void standardRightsOfView()
    {
        List<RightDescription> rights = ViewRights.select(Right.values());

        assertEquals(List.of(Right.VIEW, Right.EDIT, Right.DELETE, Right.CREATOR, Right.ADMIN, Right.PROGRAM), rights);
    }

    @Test
    void indirectImpliersOfView()
    {
        ClauseRight view = new ClauseRight("view", RuleState.ALLOW, RuleState.DENY, true, null);
        ClauseRight middle = new ClauseRight("middle", RuleState.DENY, RuleState.DENY, true, null);
        ClauseRight top = new ClauseRight("top", RuleState.DENY, RuleState.ALLOW, false, null);
        ClauseRight unrelated = new ClauseRight("unrelated", RuleState.DENY, RuleState.DENY, true, null);
        // Registered before the right it implies.
        top.addImpliedRight(middle);
        middle.addImpliedRight(view);
        unrelated.addImpliedRight(new ClauseRight("other", RuleState.DENY, RuleState.DENY, true, null));

        assertEquals(List.of(top, view, middle), ViewRights.select(List.of(top, unrelated, view, middle)));
    }

    @Test
    void roundTrip()
    {
        List<RightDescription> rights = ViewRights.select(Right.values());
        List<RightDescription> decoded = RightsTableCodec.decode(RightsTableCodec.encode(rights));

        assertEquals(rights.size(), decoded.size());
        RightTable expected = new RightTable(rights);
        RightTable actual = new RightTable(decoded);
        for (int i = 0; i < rights.size(); i++) {
            assertEquals(expected.get(i).getName(), actual.get(i).getName());
            assertEquals(expected.getDefaultState(i), actual.getDefaultState(i));
            assertEquals(expected.getTieResolutionPolicy(i), actual.getTieResolutionPolicy(i));
            assertEquals(expected.getInheritanceOverridePolicy(i), actual.getInheritanceOverridePolicy(i));
            assertEquals(expected.getImpliedRights(i), actual.getImpliedRights(i));
        }
        for (LevelType level : LevelType.values()) {
            assertEquals(expected.getEnabledRights(level), actual.getEnabledRights(level), level.name());
        }
        // Programming targets the main wiki only.
        assertNull(decoded.get(5).getTargetedEntityType());
        assertTrue(decoded.get(0).isReadOnly());
        assertEquals("programming", decoded.get(5).toString());
        RightDescription edit = decoded.get(1);
        assertThrows(UnsupportedOperationException.class, edit::getImpliedRights);
    }

    @Test
    void namesAreEncoded()
    {
        ClauseRight right = new ClauseRight("a:b;c,d é", RuleState.ALLOW, RuleState.DENY, false,
            EnumSet.of(EntityType.SPACE, EntityType.ATTACHMENT));
        String encoded = RightsTableCodec.encode(List.of(right));

        assertTrue(encoded.matches("[A-Za-z0-9%+:;,*._-]+"), encoded);
        RightDescription decoded = RightsTableCodec.decode(encoded).get(0);
        assertEquals("a:b;c,d é", decoded.getName());
        assertFalse(decoded.getInheritanceOverridePolicy());
        // Only the types of levels are kept.
        assertEquals(Set.of(EntityType.SPACE), decoded.getTargetedEntityType());
    }

    @Test
    void invalidRights()
    {
        for (String invalid : List.of("", "view:A:D:1:WSD", ":A:D:1:WSD:", "view:X:D:1:WSD:", "view:A:D:2:WSD:",
            "view:A:D:1:Q:", "view:A:D:1:WSD:1", "view:A:D:1:WSD:x")) {
            assertThrows(IllegalArgumentException.class, () -> RightsTableCodec.decode(invalid), invalid);
        }
        assertThrows(IllegalArgumentException.class, () -> RightsTableCodec.decode(null));
    }

    @Test
    void tooManyRights()
    {
        List<String> encoded = new ArrayList<>();
        for (int i = 0; i <= RightTable.MAX_SIZE; i++) {
            encoded.add("r" + i + ":A:D:1:WSD:");
        }
        List<RightDescription> rights = RightsTableCodec.decode(String.join(";", encoded));
        assertThrows(IllegalArgumentException.class, () -> new RightTable(rights));
    }
}

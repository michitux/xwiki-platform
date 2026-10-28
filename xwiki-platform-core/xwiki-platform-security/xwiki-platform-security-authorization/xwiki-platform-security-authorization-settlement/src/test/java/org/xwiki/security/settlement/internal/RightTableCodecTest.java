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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.xwiki.security.settlement.internal.TestRules.TABLE;

/**
 * Unit tests for {@link RightTableCodec}.
 *
 * @version $Id$
 */
class RightTableCodecTest
{
    @Test
    void encodeAndDecode()
    {
        RightTable decoded = RightTableCodec.decode(RightTableCodec.encode(TABLE));

        assertEquals(TABLE.size(), decoded.size());
        for (int right = 0; right < TABLE.size(); right++) {
            assertEquals(TABLE.getName(right), decoded.getName(right));
            assertEquals(TABLE.getDefaultState(right), decoded.getDefaultState(right));
            assertEquals(TABLE.getTieResolutionPolicy(right), decoded.getTieResolutionPolicy(right));
            assertEquals(TABLE.getInheritanceOverridePolicy(right), decoded.getInheritanceOverridePolicy(right));
            assertEquals(TABLE.getImpliedRights(right), decoded.getImpliedRights(right));
        }
        for (LevelType level : LevelType.values()) {
            assertEquals(TABLE.getEnabledRights(level), decoded.getEnabledRights(level));
        }
        assertEquals(TestRules.ADMIN, decoded.indexOf("admin"));
        assertEquals(-1, decoded.indexOf("unknown"));
    }

    @Test
    void decodeEmpty()
    {
        assertEquals(0, RightTableCodec.decode("").size());
    }

    @Test
    void decodeInvalid()
    {
        assertThrows(IllegalArgumentException.class, () -> RightTableCodec.decode("view|ALLOW"));
        assertThrows(IllegalArgumentException.class,
            () -> RightTableCodec.decode("view|ALLOW|DENY|1|1,unknown|1,DOCUMENT"));
    }
}

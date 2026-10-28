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
import java.util.List;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link RuleToken}.
 *
 * @version $Id$
 */
class RuleTokenTest
{
    private static final String KEY = "wiki:Space\\.With\\|Separators,.Page";

    @Test
    void encodeAndDecode()
    {
        RuleToken token = new RuleToken(KEY, 3, AccessState.ALLOW, List.of("view", "edit"),
            Arrays.asList(null, "wiki:XWiki.A|B", ""), List.of("wiki:XWiki.Group,1", "x;y\\"));

        RuleToken decoded = RuleToken.decode(token.encode());

        assertEquals(KEY, decoded.getEntityKey());
        assertEquals(3, decoded.getSequence());
        assertEquals(AccessState.ALLOW, decoded.getState());
        assertFalse(decoded.isOpaque());
        assertEquals(List.of("view", "edit"), decoded.getRights());
        // The empty string can't be a serialized reference, it stands for the guest user.
        assertEquals(Arrays.asList(null, "wiki:XWiki.A|B", null), decoded.getUsers());
        assertEquals(List.of("wiki:XWiki.Group,1", "x;y\\"), decoded.getGroups());
    }

    @Test
    void emptyLists()
    {
        RuleToken decoded = RuleToken.decode(
            new RuleToken(KEY, 0, AccessState.DENY, List.of("view"), List.of(), List.of()).encode());

        assertEquals(AccessState.DENY, decoded.getState());
        assertTrue(decoded.getUsers().isEmpty());
        assertTrue(decoded.getGroups().isEmpty());
    }

    @Test
    void sortingKeepsTheOrderOfTheRulesOfAnEntity()
    {
        TreeSet<String> sorted = new TreeSet<>();
        for (int i = 12; i >= 0; i--) {
            sorted.add(new RuleToken(KEY, i, AccessState.ALLOW, List.of("view"), List.of(), List.of()).encode());
        }

        int expected = 0;
        for (String token : sorted) {
            assertEquals(expected++, RuleToken.decode(token).getSequence());
        }
    }

    @Test
    void decodeUnknownVersionAsOpaque()
    {
        RuleToken decoded = RuleToken.decode("wiki:|00002|99|A|1,view|0|0");

        assertTrue(decoded.isOpaque());
        assertNull(decoded.getState());
        assertEquals("wiki:", decoded.getEntityKey());
        assertEquals(2, decoded.getSequence());
    }

    @Test
    void decodeOpaque()
    {
        assertTrue(RuleToken.decode(RuleToken.opaque(KEY, 1).encode()).isOpaque());
        assertTrue(RuleToken.decode("wiki:|00002|1|A|2,view|0|0").isOpaque());
    }

    @Test
    void decodeInvalid()
    {
        assertThrows(IllegalArgumentException.class, () -> RuleToken.decode("wiki:"));
        assertThrows(IllegalArgumentException.class, () -> RuleToken.decode("wiki:|x|1"));
    }
}

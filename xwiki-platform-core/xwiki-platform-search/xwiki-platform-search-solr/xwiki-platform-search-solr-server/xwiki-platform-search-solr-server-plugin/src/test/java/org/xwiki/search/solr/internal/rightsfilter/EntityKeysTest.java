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
package org.xwiki.search.solr.internal.rightsfilter;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unit tests for {@link EntityKeys}.
 *
 * @version $Id$
 */
class EntityKeysTest
{
    @Test
    void wikiKey()
    {
        assertEquals("wiki:", EntityKeys.getWikiKey("wiki:Space.Page"));
        assertEquals("wiki:", EntityKeys.getWikiKey("wiki:"));
        assertEquals("w\\:iki:", EntityKeys.getWikiKey("w\\:iki:Space.Page"));
        assertNull(EntityKeys.getWikiKey("Space.Page"));
    }

    @Test
    void kind()
    {
        assertEquals(EntityKeys.Kind.WIKI, EntityKeys.getKind("wiki:"));
        assertEquals(EntityKeys.Kind.SPACE, EntityKeys.getKind("wiki:A.B."));
        assertEquals(EntityKeys.Kind.DOCUMENT, EntityKeys.getKind("wiki:A.B"));
        // An escaped trailing separator is part of the document name, an escaped escape isn't.
        assertEquals(EntityKeys.Kind.DOCUMENT, EntityKeys.getKind("wiki:A.B\\."));
        assertEquals(EntityKeys.Kind.SPACE, EntityKeys.getKind("wiki:A.B\\\\."));
    }

    @Test
    void ancestorKeys()
    {
        assertEquals(List.of("wiki:A.B.", "wiki:A.", "wiki:"), EntityKeys.getAncestorKeys("wiki:A.B.Page"));
        assertEquals(List.of("wiki:A.", "wiki:"), EntityKeys.getAncestorKeys("wiki:A.B."));
        assertEquals(List.of(), EntityKeys.getAncestorKeys("wiki:"));
        assertEquals(List.of(), EntityKeys.getAncestorKeys("invalid"));
        // Escaped separators don't separate spaces.
        assertEquals(List.of("wiki:A\\.B.", "wiki:"), EntityKeys.getAncestorKeys("wiki:A\\.B.Page\\.1"));
        assertEquals(List.of("wiki:A\\\\.", "wiki:"), EntityKeys.getAncestorKeys("wiki:A\\\\.Page"));
    }
}

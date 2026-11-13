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
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.ObjectReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.settlement.internal.LevelType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Validates {@link EntityKeys}.
 *
 * @version $Id$
 */
class EntityKeysTest
{
    private static final DocumentReference DOCUMENT =
        new DocumentReference("sub wiki", List.of("A.B", "C/D"), "Page*+%,|:é");

    @Test
    void keys()
    {
        assertEquals("xwiki/", EntityKeys.getKey(new WikiReference("xwiki")));
        assertEquals("xwiki/A/B/", EntityKeys.getKey(new SpaceReference("xwiki", "A", "B")));
        assertEquals("xwiki/A/B/Page", EntityKeys.getKey(new DocumentReference("xwiki", List.of("A", "B"), "Page")));
        assertEquals("xwiki/A/Page", EntityKeys.getKey(new DocumentReference("xwiki", "A", "Page", Locale.FRENCH)));
        assertEquals("xwiki/A/Page",
            EntityKeys.getKey(new EntityReference("Page", EntityType.DOCUMENT, new SpaceReference("xwiki", "A"))));
        EntityReference object = new ObjectReference("XWiki.Class[0]", new DocumentReference("xwiki", "A", "B"));
        assertThrows(IllegalArgumentException.class, () -> EntityKeys.getKey(object));
    }

    @Test
    void namesAreEncoded()
    {
        String key = EntityKeys.getKey(DOCUMENT);

        assertTrue(key.matches("[A-Za-z0-9%+_/-]+"), key);
        assertEquals(DOCUMENT, EntityKeys.getDocumentReference(key));
        assertEquals(new WikiReference("sub wiki"), EntityKeys.getWikiReference(key));
        assertEquals("sub+wiki/", EntityKeys.getWikiKey(key));
    }

    @Test
    void hierarchy()
    {
        String document = EntityKeys.getKey(DOCUMENT);
        String space = EntityKeys.getParentKey(document);
        String parentSpace = EntityKeys.getParentKey(space);
        String wiki = EntityKeys.getParentKey(parentSpace);

        assertEquals(EntityKeys.getKey(DOCUMENT.getLastSpaceReference()), space);
        assertEquals(EntityKeys.getKey(DOCUMENT.getLastSpaceReference().getParent()), parentSpace);
        assertEquals("sub+wiki/", wiki);
        assertEquals(EntityKeys.MAIN_WIKI_KEY, EntityKeys.getParentKey(wiki));
        assertNull(EntityKeys.getParentKey(EntityKeys.MAIN_WIKI_KEY));
        assertTrue(document.startsWith(space) && space.startsWith(parentSpace) && parentSpace.startsWith(wiki));

        assertEquals(LevelType.DOCUMENT, EntityKeys.getLevelType(document));
        assertEquals(LevelType.SPACE, EntityKeys.getLevelType(space));
        assertEquals(LevelType.SPACE, EntityKeys.getLevelType(parentSpace));
        assertEquals(LevelType.WIKI, EntityKeys.getLevelType(wiki));
        assertEquals(LevelType.MAIN_WIKI, EntityKeys.getLevelType(EntityKeys.MAIN_WIKI_KEY));
        assertFalse(EntityKeys.isDocument(space));
        assertTrue(EntityKeys.isWiki(wiki));
        assertFalse(EntityKeys.isWiki(space));
        assertEquals(List.of(space, parentSpace, wiki), EntityKeys.getAncestorKeys(document));
        assertEquals(List.of(), EntityKeys.getAncestorKeys(wiki));
        assertTrue(EntityKeys.isValid(document));
        assertFalse(EntityKeys.isValid("/A/"));
        assertFalse(EntityKeys.isValid("A"));
        assertFalse(EntityKeys.isValid(null));
    }

    @Test
    void invalidKeys()
    {
        assertThrows(IllegalArgumentException.class, () -> EntityKeys.getWikiKey("nowiki"));
        assertThrows(IllegalArgumentException.class, () -> EntityKeys.getWikiKey("/A/B"));
        assertThrows(IllegalArgumentException.class, () -> EntityKeys.getDocumentReference("xwiki/A/"));
        assertThrows(IllegalArgumentException.class, () -> EntityKeys.getDocumentReference("xwiki/Page"));
        assertThrows(IllegalArgumentException.class, () -> EntityKeys.getDocumentReference("xwiki//Page"));
    }
}

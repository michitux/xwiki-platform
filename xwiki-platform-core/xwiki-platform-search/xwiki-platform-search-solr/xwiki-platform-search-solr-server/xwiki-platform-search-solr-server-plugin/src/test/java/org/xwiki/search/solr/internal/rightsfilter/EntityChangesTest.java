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

import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unit tests for {@link EntityChanges}.
 *
 * @version $Id$
 */
class EntityChangesTest
{
    private static final String A = "xwiki:A.";

    private static final String B = "xwiki:B.Page";

    private static final String C = "xwiki:C.";

    @Test
    void getKeysSince()
    {
        EntityChanges first = new EntityChanges(1, null, null);
        EntityChanges second = new EntityChanges(2, Set.of(A), first);
        EntityChanges third = new EntityChanges(3, Set.of(B, C), second);

        assertEquals(Set.of(), third.getKeysSince(3));
        assertEquals(Set.of(B, C), third.getKeysSince(2));
        assertEquals(Set.of(A, B, C), third.getKeysSince(1));
        // The entities were numbered again in the first generation.
        assertNull(third.getKeysSince(0));
        // A newer generation.
        assertNull(second.getKeysSince(3));
    }

    @Test
    void truncate()
    {
        EntityChanges first = new EntityChanges(1, Set.of(A), null);
        EntityChanges second = new EntityChanges(2, Set.of(B), first);
        EntityChanges third = new EntityChanges(3, Set.of(C), second);

        third.truncate(2);

        assertEquals(Set.of(C), third.getKeysSince(2));
        // The changes of the second generation are kept, but not the generation before them.
        assertNull(third.getKeysSince(1));
    }
}

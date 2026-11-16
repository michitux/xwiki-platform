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


import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Unit tests for {@link EntityChanges}.
 *
 * @version $Id$
 */
class EntityChangesTest
{
    private static final byte A = VerdictArrays.ALLOW;

    private static final byte D = VerdictArrays.DENY;

    private static final byte U = VerdictArrays.UNKNOWN;

    /**
     * @return verdicts of the given values
     */
    private static int[] verdicts(byte... values)
    {
        int[] verdicts = VerdictArrays.create(values.length);
        for (int entity = 0; entity < values.length; entity++) {
            if (values[entity] != U) {
                VerdictArrays.set(verdicts, entity, values[entity]);
            }
        }
        return verdicts;
    }

    @Test
    void update()
    {
        EntityChanges first = new EntityChanges(1, null, null);
        EntityChanges second = new EntityChanges(2, new int[] { 1 }, first);
        EntityChanges third = new EntityChanges(3, new int[] { 0, 2 }, second);
        int[] verdicts = verdicts(A, D, A, D);

        assertArrayEquals(verdicts(A, D, A, D, U), third.update(verdicts, 3, 5));
        assertArrayEquals(verdicts(U, D, U, D, U), third.update(verdicts, 2, 5));
        assertArrayEquals(verdicts(U, U, U, D), third.update(verdicts, 1, 4));
        // All the verdicts may have changed in the first generation.
        assertNull(third.update(verdicts, 0, 4));
        // A newer generation.
        assertNull(second.update(verdicts, 3, 4));
    }

    @Test
    void truncate()
    {
        EntityChanges first = new EntityChanges(1, new int[] { 0 }, null);
        EntityChanges second = new EntityChanges(2, new int[] { 1, 2 }, first);
        EntityChanges third = new EntityChanges(3, new int[] { 3 }, second);

        third.truncate(3);

        assertArrayEquals(verdicts(A, A, A, U), third.update(verdicts(A, A, A, A), 2, 4));
        // The changes of the second generation are kept, but not the generation before them.
        assertNull(third.update(verdicts(U, U, U, U), 1, 4));
    }
}

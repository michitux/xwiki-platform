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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Unit tests for {@link VerdictArrays}.
 *
 * @version $Id$
 */
class VerdictArraysTest
{
    @Test
    void setGetAndClearAcrossWords()
    {
        int[] verdicts = VerdictArrays.create(33);
        assertEquals(3, verdicts.length);

        VerdictArrays.set(verdicts, 0, VerdictArrays.ALLOW);
        VerdictArrays.set(verdicts, 15, VerdictArrays.DENY);
        VerdictArrays.set(verdicts, 16, VerdictArrays.ALLOW);
        VerdictArrays.set(verdicts, 32, VerdictArrays.DENY);

        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(verdicts, 0));
        assertEquals(VerdictArrays.UNKNOWN, VerdictArrays.get(verdicts, 1));
        assertEquals(VerdictArrays.DENY, VerdictArrays.get(verdicts, 15));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(verdicts, 16));
        assertEquals(VerdictArrays.DENY, VerdictArrays.get(verdicts, 32));

        VerdictArrays.clear(verdicts, 15);
        assertEquals(VerdictArrays.UNKNOWN, VerdictArrays.get(verdicts, 15));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(verdicts, 0));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(verdicts, 16));
    }

    @Test
    void copyOfAddsUnknownVerdicts()
    {
        int[] verdicts = VerdictArrays.create(3);
        VerdictArrays.set(verdicts, 2, VerdictArrays.DENY);

        int[] copy = VerdictArrays.copyOf(verdicts, 40);

        assertEquals(3, copy.length);
        assertEquals(VerdictArrays.DENY, VerdictArrays.get(copy, 2));
        for (int entity = 3; entity < 40; entity++) {
            assertEquals(VerdictArrays.UNKNOWN, VerdictArrays.get(copy, entity));
        }
        assertEquals(12, VerdictArrays.getSize(copy));
    }

    @Test
    void concurrentSettlementsKeepAllVerdicts() throws Exception
    {
        int entities = 64 * 1024;
        int threads = 8;
        int[] verdicts = VerdictArrays.create(entities);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                int first = thread;
                // Each thread sets every eighth verdict, so that all the threads write to all the words.
                futures.add(executor.submit(() -> {
                    for (int entity = first; entity < entities; entity += threads) {
                        VerdictArrays.set(verdicts, entity, entity % 3 == 0 ? VerdictArrays.DENY : VerdictArrays.ALLOW);
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdown();
        }

        byte[] expected = new byte[entities];
        byte[] actual = new byte[entities];
        for (int entity = 0; entity < entities; entity++) {
            expected[entity] = entity % 3 == 0 ? VerdictArrays.DENY : VerdictArrays.ALLOW;
            actual[entity] = VerdictArrays.get(verdicts, entity);
        }
        assertArrayEquals(expected, actual);
    }
}

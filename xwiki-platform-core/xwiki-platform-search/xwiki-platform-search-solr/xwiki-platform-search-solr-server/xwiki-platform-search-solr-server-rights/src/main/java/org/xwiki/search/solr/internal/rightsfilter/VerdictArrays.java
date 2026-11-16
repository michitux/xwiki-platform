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

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;

/**
 * Verdicts indexed by entity, packed in 2 bits per entity: {@link #UNKNOWN}, {@link #ALLOW} or {@link #DENY}.
 * <p>
 * Concurrent queries settle verdicts of the same array, sharing words. A verdict is only ever set over an unknown one,
 * which only sets bits, so it's set with an atomic bitwise or: concurrent settlements never lose each other's verdicts.
 * Clearing verdicts is a plain write, done on a copy before it's shared.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
final class VerdictArrays
{
    /** The verdict of an entity whose view right hasn't been settled yet. */
    static final byte UNKNOWN = 0;

    /** The verdict of an entity where the view right is allowed. */
    static final byte ALLOW = 1;

    /** The verdict of an entity where the view right is denied. */
    static final byte DENY = 2;

    private static final int BITS = 2;

    /** The number of verdicts in each int, as a shift. */
    private static final int ENTITIES_PER_WORD_SHIFT = 4;

    private static final int ENTITY_IN_WORD_MASK = (1 << ENTITIES_PER_WORD_SHIFT) - 1;

    private static final int VERDICT_MASK = (1 << BITS) - 1;

    private static final VarHandle WORDS = MethodHandles.arrayElementVarHandle(int[].class);

    private VerdictArrays()
    {
    }

    /**
     * @param entityCount the number of entities
     * @return verdicts for the entities, all unknown
     */
    static int[] create(int entityCount)
    {
        return new int[getLength(entityCount)];
    }

    /**
     * @param verdicts verdicts
     * @param entityCount the number of entities of the copy, at least the number of entities of the verdicts
     * @return a copy of the verdicts, where the verdicts of the added entities are unknown
     */
    static int[] copyOf(int[] verdicts, int entityCount)
    {
        return Arrays.copyOf(verdicts, getLength(entityCount));
    }

    private static int getLength(int entityCount)
    {
        return (entityCount + ENTITY_IN_WORD_MASK) >>> ENTITIES_PER_WORD_SHIFT;
    }

    /**
     * @param verdicts verdicts
     * @param entity the index of an entity
     * @return the verdict of the entity
     */
    static byte get(int[] verdicts, int entity)
    {
        return (byte) ((verdicts[entity >>> ENTITIES_PER_WORD_SHIFT] >>> getShift(entity)) & VERDICT_MASK);
    }

    /**
     * Set the verdict of an entity whose verdict is unknown.
     *
     * @param verdicts verdicts
     * @param entity the index of an entity
     * @param verdict the verdict, {@link #ALLOW} or {@link #DENY}
     */
    static void set(int[] verdicts, int entity, byte verdict)
    {
        WORDS.getAndBitwiseOr(verdicts, entity >>> ENTITIES_PER_WORD_SHIFT, verdict << getShift(entity));
    }

    /**
     * Make the verdict of an entity unknown, in verdicts that no query uses yet.
     *
     * @param verdicts verdicts
     * @param entity the index of an entity
     */
    static void clear(int[] verdicts, int entity)
    {
        verdicts[entity >>> ENTITIES_PER_WORD_SHIFT] &= ~(VERDICT_MASK << getShift(entity));
    }

    /**
     * @param verdicts verdicts
     * @return the number of bytes used by the verdicts
     */
    static int getSize(int[] verdicts)
    {
        return verdicts.length * Integer.BYTES;
    }

    private static int getShift(int entity)
    {
        return (entity & ENTITY_IN_WORD_MASK) * BITS;
    }
}

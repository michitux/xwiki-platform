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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * The descriptions of the rights known to a settlement: their policies, the rights they imply and the levels where
 * they are enabled. Rights are identified by their index in the table (at most 64, like XWiki's {@code RightSet}), so
 * that sets of rights are {@code long} masks.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightTable
{
    /** The maximum number of rights in a table. */
    public static final int MAX_SIZE = Long.SIZE;

    private final String[] names;

    private final AccessState[] defaultStates;

    private final AccessState[] tieResolutionPolicies;

    private final boolean[] inheritanceOverridePolicies;

    private final long[] impliedRights;

    private final long[] enabledRights;

    /**
     * Builds a {@link RightTable}.
     *
     * @version $Id$
     */
    public static final class Builder
    {
        private final List<String> names = new ArrayList<>();

        private final List<AccessState> defaultStates = new ArrayList<>();

        private final List<AccessState> tieResolutionPolicies = new ArrayList<>();

        private final List<Boolean> inheritanceOverridePolicies = new ArrayList<>();

        private final long[] impliedRights = new long[MAX_SIZE];

        private final long[] enabledRights = new long[LevelType.values().length];

        /**
         * Add a right at the next index.
         *
         * @param name the name of the right
         * @param defaultState the state of the right when no rule decides it
         * @param tieResolutionPolicy the state of the right when rules of the same priority conflict
         * @param inheritanceOverridePolicy {@code false} if an allow at a less specific level overrides a deny at a
         *     more specific level
         * @param enabledLevels the types of levels where the right is enabled
         * @return the index of the added right
         */
        public int add(String name, AccessState defaultState, AccessState tieResolutionPolicy,
            boolean inheritanceOverridePolicy, Collection<LevelType> enabledLevels)
        {
            int index = this.names.size();
            if (index >= MAX_SIZE) {
                throw new IndexOutOfBoundsException("A right table can't hold more than " + MAX_SIZE + " rights");
            }
            this.names.add(name);
            this.defaultStates.add(defaultState);
            this.tieResolutionPolicies.add(tieResolutionPolicy);
            this.inheritanceOverridePolicies.add(inheritanceOverridePolicy);
            for (LevelType level : enabledLevels) {
                this.enabledRights[level.ordinal()] |= 1L << index;
            }

            return index;
        }

        /**
         * @param right the index of a right already added
         * @param implied the rights directly implied by the right, as a mask of indexes
         * @return this builder
         */
        public Builder setImpliedRights(int right, long implied)
        {
            this.impliedRights[right] = implied;
            return this;
        }

        /**
         * @param name the name of a right
         * @return the index of the right, or -1 if no right with this name was added
         */
        public int indexOf(String name)
        {
            return this.names.indexOf(name);
        }

        /**
         * @return the table
         */
        public RightTable build()
        {
            return new RightTable(this);
        }
    }

    private RightTable(Builder builder)
    {
        int size = builder.names.size();
        this.names = builder.names.toArray(new String[0]);
        this.defaultStates = builder.defaultStates.toArray(new AccessState[0]);
        this.tieResolutionPolicies = builder.tieResolutionPolicies.toArray(new AccessState[0]);
        this.inheritanceOverridePolicies = new boolean[size];
        for (int i = 0; i < size; i++) {
            this.inheritanceOverridePolicies[i] = builder.inheritanceOverridePolicies.get(i);
        }
        this.impliedRights = Arrays.copyOf(builder.impliedRights, size);
        this.enabledRights = builder.enabledRights.clone();
    }

    /**
     * @return the number of rights in the table
     */
    public int size()
    {
        return this.names.length;
    }

    /**
     * @param right the index of a right
     * @return the name of the right
     */
    public String getName(int right)
    {
        return this.names[right];
    }

    /**
     * @param name the name of a right
     * @return the index of the right, or -1 if the table doesn't contain it
     */
    public int indexOf(String name)
    {
        for (int i = 0; i < this.names.length; i++) {
            if (this.names[i].equals(name)) {
                return i;
            }
        }

        return -1;
    }

    /**
     * @param right the index of a right
     * @return the state of the right when no rule decides it
     */
    public AccessState getDefaultState(int right)
    {
        return this.defaultStates[right];
    }

    /**
     * @param right the index of a right
     * @return the state of the right when rules of the same priority conflict
     */
    public AccessState getTieResolutionPolicy(int right)
    {
        return this.tieResolutionPolicies[right];
    }

    /**
     * @param right the index of a right
     * @return {@code false} if an allow at a less specific level overrides a deny at a more specific level
     */
    public boolean getInheritanceOverridePolicy(int right)
    {
        return this.inheritanceOverridePolicies[right];
    }

    /**
     * @param right the index of a right
     * @return the rights directly implied by the right, as a mask of indexes
     */
    public long getImpliedRights(int right)
    {
        return this.impliedRights[right];
    }

    /**
     * @param level the type of a level
     * @return the rights enabled at this type of level, as a mask of indexes
     */
    public long getEnabledRights(LevelType level)
    {
        return this.enabledRights[level.ordinal()];
    }

    /**
     * @return the mask of all the rights of the table
     */
    public long getAllRights()
    {
        return this.names.length == MAX_SIZE ? -1L : (1L << this.names.length) - 1;
    }
}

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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.xwiki.model.EntityType;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.RuleState;

/**
 * The rights known to a settlement, in the order in which the settlement evaluates them. Rights are identified by their
 * index in the table (at most 64, like XWiki's {@code RightSet}), so that sets of rights are {@code long} masks. The
 * table precomputes, as masks, the rights each right implies and the rights enabled at each type of level.
 * <p>
 * The order matters: within a level, an allowed right passes its policies to the rights it implies, which only
 * affects the rights evaluated after it.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightTable
{
    /** The maximum number of rights in a table. */
    public static final int MAX_SIZE = Long.SIZE;

    private final RightDescription[] rights;

    private final Map<String, Integer> indexes = new HashMap<>();

    private final long[] impliedRights;

    private final long[] enabledRights = new long[LevelType.values().length];

    /**
     * @param rights the rights, in the order in which they are evaluated, with distinct names; implications of rights
     *     that aren't in the list are ignored
     */
    public RightTable(List<? extends RightDescription> rights)
    {
        if (rights.size() > MAX_SIZE) {
            throw new IllegalArgumentException("A right table can't hold more than " + MAX_SIZE + " rights");
        }
        this.rights = rights.toArray(new RightDescription[0]);
        for (int i = 0; i < this.rights.length; i++) {
            if (this.indexes.putIfAbsent(this.rights[i].getName(), i) != null) {
                throw new IllegalArgumentException("Duplicate right [" + this.rights[i].getName() + "]");
            }
        }
        this.impliedRights = new long[this.rights.length];
        for (int i = 0; i < this.rights.length; i++) {
            for (RightDescription implied : this.rights[i].getImpliedRightDescriptions()) {
                Integer index = this.indexes.get(implied.getName());
                if (index != null) {
                    this.impliedRights[i] |= 1L << index;
                }
            }
            for (LevelType level : getEnabledLevels(this.rights[i].getTargetedEntityType())) {
                this.enabledRights[level.ordinal()] |= 1L << i;
            }
        }
    }

    private static List<LevelType> getEnabledLevels(Set<EntityType> targetedTypes)
    {
        // No targeted type means the main wiki only, and a right enabled on wikis is also enabled on the main wiki.
        if (targetedTypes == null) {
            return List.of(LevelType.MAIN_WIKI);
        }
        return targetedTypes.stream().map(LevelType::of).filter(level -> level != null).flatMap(
            level -> level == LevelType.WIKI ? List.of(LevelType.MAIN_WIKI, LevelType.WIKI).stream()
                : List.of(level).stream()).toList();
    }

    /**
     * @return the number of rights in the table
     */
    public int size()
    {
        return this.rights.length;
    }

    /**
     * @param right the index of a right
     * @return the description of the right
     */
    public RightDescription get(int right)
    {
        return this.rights[right];
    }

    /**
     * @param name the name of a right
     * @return the index of the right, or -1 if the table doesn't contain it
     */
    public int indexOf(String name)
    {
        Integer index = this.indexes.get(name);
        return index != null ? index : -1;
    }

    /**
     * @param right the index of a right
     * @return the state of the right when no rule decides it
     */
    public RuleState getDefaultState(int right)
    {
        return this.rights[right].getDefaultState();
    }

    /**
     * @param right the index of a right
     * @return the state of the right when rules of the same priority conflict
     */
    public RuleState getTieResolutionPolicy(int right)
    {
        return this.rights[right].getTieResolutionPolicy();
    }

    /**
     * @param right the index of a right
     * @return {@code false} if an allow at a less specific level overrides a deny at a more specific level
     */
    public boolean getInheritanceOverridePolicy(int right)
    {
        return this.rights[right].getInheritanceOverridePolicy();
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
     * @param level the type of a level, {@code null} for an entity that isn't a level of the hierarchy
     * @return the rights enabled at this type of level, as a mask of indexes
     */
    public long getEnabledRights(LevelType level)
    {
        return level != null ? this.enabledRights[level.ordinal()] : 0;
    }

    /**
     * @return the mask of all the rights of the table
     */
    public long getAllRights()
    {
        return this.rights.length == MAX_SIZE ? -1L : (1L << this.rights.length) - 1;
    }
}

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
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.authorization.GroupListingSecurityRule;

/**
 * All the groups of the user an access is settled for. Rules that list the groups they match
 * ({@link GroupListingSecurityRule}) are matched through an index of the groups by reference, built on first use, so
 * that the cost of matching them doesn't grow with the number of groups of the user. Create it once per user and reuse
 * it for all the settlements of the user to build the index only once.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class SettlementGroups
{
    private final Collection<GroupSecurityReference> groups;

    private volatile Index index;

    /**
     * The groups in their iteration order, and the position of each original reference in it.
     */
    private static final class Index
    {
        private final List<GroupSecurityReference> groups;

        private final Map<DocumentReference, Integer> positions;

        Index(Collection<GroupSecurityReference> groups)
        {
            this.groups = new ArrayList<>(groups);
            this.positions = new HashMap<>();
            for (int i = 0; i < this.groups.size(); i++) {
                // Keep the first position of a reference, which is the one an iteration over the groups finds first.
                this.positions.putIfAbsent(this.groups.get(i).getOriginalReference(), i);
            }
        }
    }

    /**
     * @param groups all the groups of the user, including the groups of its groups, which must not be modified
     *     afterwards
     */
    public SettlementGroups(Collection<GroupSecurityReference> groups)
    {
        this.groups = groups;
    }

    /**
     * @return all the groups of the user
     */
    public Collection<GroupSecurityReference> getAll()
    {
        return this.groups;
    }

    /**
     * @return the number of groups of the user
     */
    public int size()
    {
        return this.groups.size();
    }

    /**
     * @param reference the original reference of a group
     * @return the position of the first group with the reference in the iteration order of the groups, or -1 if the
     *     user isn't in such a group
     */
    public int indexOf(DocumentReference reference)
    {
        Integer position = getIndex().positions.get(reference);
        return position != null ? position : -1;
    }

    /**
     * @param position a position returned by {@link #indexOf(DocumentReference)}
     * @return the group at the position
     */
    public GroupSecurityReference get(int position)
    {
        return getIndex().groups.get(position);
    }

    private Index getIndex()
    {
        Index currentIndex = this.index;
        if (currentIndex == null) {
            // Concurrent first uses build equivalent indexes, any of them can be kept.
            currentIndex = new Index(this.groups);
            this.index = currentIndex;
        }
        return currentIndex;
    }
}

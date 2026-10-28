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

import java.util.Collection;

/**
 * Gives the settlement access to rules of an arbitrary type, so that each side can keep its own rule representation
 * and the settlement doesn't allocate a wrapper per rule.
 *
 * @param <R> the type of the rules
 * @param <U> the type of the user the access is settled for
 * @param <G> the type of the groups of the user
 * @version $Id$
 * @since 18.10.0RC1
 */
public interface RuleAdapter<R, U, G>
{
    /**
     * @param rule the rule
     * @return the state the rule applies to the rights and subjects it matches
     */
    AccessState getState(R rule);

    /**
     * @param rule the rule
     * @param right the index of the right in the {@link RightTable}
     * @return {@code true} if the rule applies to the right
     */
    boolean matchRight(R rule, int right);

    /**
     * @param rule the rule
     * @param user the user
     * @return {@code true} if the rule applies to the user
     */
    boolean matchUser(R rule, U user);

    /**
     * @param rule the rule
     * @param group a group of the user
     * @return {@code true} if the rule applies to the group
     */
    boolean matchGroup(R rule, G group);

    /**
     * Lets a rule list the groups it matches, so that matching it doesn't require calling
     * {@link #matchGroup(Object, Object)} for each group of the user, which is expensive for users in many groups.
     *
     * @param rule the rule
     * @return the keys (see {@link #getGroupKey(Object)}) of exactly the groups for which
     *     {@link #matchGroup(Object, Object)} returns {@code true}, or {@code null} if the rule can't list them
     */
    default Collection<?> getGroupKeys(R rule)
    {
        return null;
    }

    /**
     * @param group a group of the user
     * @return the key identifying the group in the lists of {@link #getGroupKeys(Object)}
     */
    default Object getGroupKey(G group)
    {
        return group;
    }
}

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
 * Settles the access of a user from the rules of each level of an entity hierarchy: the access of each level is
 * computed by the concrete settlement, then merged with the access of the more specific levels, and the rights that
 * are still undetermined get their default state.
 * <p>
 * This is the one implementation of XWiki's settlement algorithm: XWiki's authorization settlers and the Solr rights
 * filter both call it, each through a {@link RuleAdapter} for its own rule representation.
 *
 * @param <R> the type of the rules
 * @param <U> the type of the user the access is settled for
 * @param <G> the type of the groups of the user
 * @version $Id$
 * @since 18.10.0RC1
 */
public abstract class AbstractSettlement<R, U, G>
{
    protected final RuleAdapter<R, U, G> adapter;

    /**
     * The current tie resolution and inheritance policies of each right, which implied rights take from the right
     * implying them.
     *
     * @version $Id$
     */
    protected static final class Policies
    {
        private final RightTable table;

        private long allowTie;

        private long noOverride;

        Policies(RightTable table)
        {
            this.table = table;
            for (int right = 0; right < table.size(); right++) {
                set(right, right);
            }
        }

        /**
         * Set the current tie and inheritance policy of an implied right to the policies of the original right. Once
         * allowed, the resolution policy can't be denied. Once a no override policy is set, it can't be revoked.
         *
         * @param impliedRight the implied right to set
         * @param originalRight the original right to get the policies from
         */
        public void set(int impliedRight, int originalRight)
        {
            if (this.table.getTieResolutionPolicy(originalRight) == AccessState.ALLOW) {
                this.allowTie |= 1L << impliedRight;
            }
            if (!this.table.getInheritanceOverridePolicy(originalRight)) {
                this.noOverride |= 1L << impliedRight;
            }
        }

        /**
         * @param right the right to check
         * @return the current tie resolution policy of this right
         */
        public AccessState getTieResolutionPolicy(int right)
        {
            return (this.allowTie & (1L << right)) != 0 ? AccessState.ALLOW : AccessState.DENY;
        }

        /**
         * @param right the right to check
         * @return the current inheritance override policy of this right
         */
        public boolean getInheritanceOverridePolicy(int right)
        {
            return (this.noOverride & (1L << right)) == 0;
        }
    }

    /**
     * @param adapter the adapter giving access to the rules
     */
    protected AbstractSettlement(RuleAdapter<R, U, G> adapter)
    {
        this.adapter = adapter;
    }

    /**
     * Settle the access of a user.
     *
     * @param table the descriptions of the rights
     * @param user the user
     * @param groups all the groups of the user, including the groups of its groups
     * @param levels the levels of the entity hierarchy, the most specific first; empty levels are skipped
     * @param denyUndetermined {@code true} if rights that no rule decides are denied instead of getting their default
     *     state, which is the case for local users of another wiki than the one of the entity
     * @return the access of the user
     */
    public SettledAccess settle(RightTable table, U user, Collection<G> groups,
        Iterable<SettlementLevel<R>> levels, boolean denyUndetermined)
    {
        return settle(table, user, createGroups(groups), levels, denyUndetermined);
    }

    /**
     * @param groups all the groups of a user, including the groups of its groups
     * @return the groups, to be reused for all the settlements of the user
     */
    public UserGroups<G> createGroups(Collection<G> groups)
    {
        return new UserGroups<>(groups, this.adapter::getGroupKey);
    }

    /**
     * Settle the access of a user.
     *
     * @param table the descriptions of the rights
     * @param user the user
     * @param groups all the groups of the user, including the groups of its groups
     * @param levels the levels of the entity hierarchy, the most specific first; empty levels are skipped
     * @param denyUndetermined {@code true} if rights that no rule decides are denied instead of getting their default
     *     state, which is the case for local users of another wiki than the one of the entity
     * @return the access of the user
     */
    public SettledAccess settle(RightTable table, U user, UserGroups<G> groups,
        Iterable<SettlementLevel<R>> levels, boolean denyUndetermined)
    {
        SettledAccess access = new SettledAccess();
        Policies policies = new Policies(table);

        for (SettlementLevel<R> level : levels) {
            if (!level.getRules().isEmpty()) {
                merge(settle(table, user, groups, level, policies), access, level.getEnabledRights(), policies);
            }
        }

        applyDefaults(table, access, denyUndetermined);

        return access;
    }

    /**
     * Compute the access of one level of the hierarchy.
     *
     * @param table the descriptions of the rights
     * @param user the user
     * @param groups the groups of the user
     * @param level the level to settle
     * @param policies the current policies
     * @return the access of the user at this level
     */
    protected abstract SettledAccess settle(RightTable table, U user, UserGroups<G> groups, SettlementLevel<R> level,
        Policies policies);

    private void applyDefaults(RightTable table, SettledAccess access, boolean denyUndetermined)
    {
        for (int right = 0; right < table.size(); right++) {
            if (access.get(right) == AccessState.UNDETERMINED) {
                if (denyUndetermined) {
                    access.deny(right);
                } else {
                    access.set(right, table.getDefaultState(right));
                }
            }
        }
    }

    private void merge(SettledAccess currentAccess, SettledAccess access, long enabledRights, Policies policies)
    {
        for (long remaining = enabledRights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            AccessState current = currentAccess.get(right);
            // Skip undetermined rights
            if (current == AccessState.UNDETERMINED) {
                continue;
            }
            if (access.get(right) == AccessState.UNDETERMINED) {
                access.set(right, current);
                continue;
            }
            if (current == AccessState.ALLOW && !policies.getInheritanceOverridePolicy(right)) {
                access.allow(right);
            }
        }
    }

    /**
     * @param rule a rule
     * @param groups the groups of the user
     * @return the first group of the user, in the iteration order of the groups, that the rule matches, or {@code null}
     *     if it matches none
     */
    protected G getMatchingGroup(R rule, UserGroups<G> groups)
    {
        Collection<?> keys = this.adapter.getGroupKeys(rule);
        if (keys != null && keys.size() < groups.size()) {
            int first = -1;
            for (Object key : keys) {
                int position = groups.indexOf(key);
                if (position >= 0 && (first < 0 || position < first)) {
                    first = position;
                }
            }
            return first >= 0 ? groups.get(first) : null;
        }

        for (G group : groups.getAll()) {
            if (this.adapter.matchGroup(rule, group)) {
                return group;
            }
        }
        return null;
    }
}

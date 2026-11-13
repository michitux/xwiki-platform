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

import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.authorization.GroupListingSecurityRule;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;

/**
 * Settles the access of a user from the rules of each level of an entity hierarchy: the access of each level is
 * computed by the concrete settlement, then merged with the access of the more specific levels, and the rights that
 * are still undetermined get their default state.
 * <p>
 * This is the one implementation of XWiki's settlement algorithm: XWiki's authorization settlers and the Solr rights
 * filter both call it. Rights that aren't registered as {@link Right}s, e.g., the custom rights the Solr rights filter
 * receives with each query, are matched with {@link SecurityRule#match(RightDescription)}.
 * @version $Id$
 * @since 18.10.0RC1
 */
public abstract class AbstractSettlement
{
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
            if (this.table.getTieResolutionPolicy(originalRight) == RuleState.ALLOW) {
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
        public RuleState getTieResolutionPolicy(int right)
        {
            return (this.allowTie & (1L << right)) != 0 ? RuleState.ALLOW : RuleState.DENY;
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
     * Settle the access of a user.
     *
     * @param table the descriptions of the rights
     * @param user the user
     * @param groups all the groups of the user, including the groups of its groups
     * @param levels the levels of the entity hierarchy, the most specific first; empty levels are skipped
     * @param denyUndetermined {@code true} if rights that no rule decides are denied instead of getting their default
     *     state, see {@link #isDenyUndetermined(UserSecurityReference, EntityReference)}
     * @return the access of the user
     */
    public SettledAccess settle(RightTable table, UserSecurityReference user,
        Collection<GroupSecurityReference> groups, Iterable<SettlementLevel> levels, boolean denyUndetermined)
    {
        return settle(table, user, new SettlementGroups(groups), levels, denyUndetermined);
    }

    /**
     * Settle the access of a user.
     *
     * @param table the descriptions of the rights
     * @param user the user
     * @param groups all the groups of the user, including the groups of its groups
     * @param levels the levels of the entity hierarchy, the most specific first; empty levels are skipped
     * @param denyUndetermined {@code true} if rights that no rule decides are denied instead of getting their default
     *     state, see {@link #isDenyUndetermined(UserSecurityReference, EntityReference)}
     * @return the access of the user
     */
    public SettledAccess settle(RightTable table, UserSecurityReference user, SettlementGroups groups,
        Iterable<SettlementLevel> levels, boolean denyUndetermined)
    {
        SettledAccess access = new SettledAccess();
        Policies policies = new Policies(table);

        for (SettlementLevel level : levels) {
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
    protected abstract SettledAccess settle(RightTable table, UserSecurityReference user, SettlementGroups groups,
        SettlementLevel level, Policies policies);

    private void applyDefaults(RightTable table, SettledAccess access, boolean denyUndetermined)
    {
        for (int right = 0; right < table.size(); right++) {
            if (access.get(right) == RuleState.UNDETERMINED) {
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
            RuleState current = currentAccess.get(right);
            // Skip undetermined rights
            if (current == RuleState.UNDETERMINED) {
                continue;
            }
            if (access.get(right) == RuleState.UNDETERMINED) {
                access.set(right, current);
                continue;
            }
            if (current == RuleState.ALLOW && !policies.getInheritanceOverridePolicy(right)) {
                access.allow(right);
            }
        }
    }

    /**
     * @param rule a rule
     * @param right the index of a right
     * @param table the rights
     * @return {@code true} if the rule applies to the right
     */
    public static boolean matchRight(SecurityRule rule, int right, RightTable table)
    {
        // Registered rights are matched with match(Right), which every rule implements, so that the result doesn't
        // depend on the default implementation of match(RightDescription), which e.g. a mocked rule doesn't run.
        RightDescription description = table.get(right);
        return description instanceof Right registeredRight ? rule.match(registeredRight) : rule.match(description);
    }

    /**
     * @param rule a rule
     * @param groups the groups of the user
     * @return the first group of the user, in the iteration order of the groups, that the rule matches, or {@code null}
     *     if it matches none
     */
    protected static GroupSecurityReference getMatchingGroup(SecurityRule rule, SettlementGroups groups)
    {
        if (rule instanceof GroupListingSecurityRule listingRule) {
            Collection<DocumentReference> references = listingRule.getGroups();
            if (references.size() < groups.size()) {
                int first = -1;
                for (DocumentReference reference : references) {
                    int position = groups.indexOf(reference);
                    if (position >= 0 && (first < 0 || position < first)) {
                        first = position;
                    }
                }
                return first >= 0 ? groups.get(first) : null;
            }
        }
        for (GroupSecurityReference group : groups.getAll()) {
            if (rule.match(group)) {
                return group;
            }
        }
        return null;
    }

    /**
     * Rights that no rule decides are denied to local users of another wiki than the one of the entity, instead of
     * getting their default state.
     *
     * @param user the user the access is settled for
     * @param entity the entity the access is settled on, or {@code null} if the hierarchy has no level
     * @return {@code true} if the settlement must deny the rights that no rule decides
     */
    public static boolean isDenyUndetermined(UserSecurityReference user, EntityReference entity)
    {
        return entity != null && !user.isGlobal()
            && !user.getOriginalReference().getWikiReference().equals(entity.extractReference(EntityType.WIKI));
    }
}

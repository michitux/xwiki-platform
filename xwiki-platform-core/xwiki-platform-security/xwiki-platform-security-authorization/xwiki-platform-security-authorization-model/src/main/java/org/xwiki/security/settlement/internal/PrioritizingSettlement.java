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

import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;

/**
 * A settlement where, within a level, the rule with the highest priority wins: user rules have the highest priority,
 * then rules of groups other than {@code XWikiAllGroup}, then rules of {@code XWikiAllGroup}; conflicts between rules
 * of the same priority are resolved by the tie resolution policy of the right. Unlike the {@link DefaultSettlement}, an allow doesn't implicitly deny the
 * right to everyone else.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class PrioritizingSettlement extends AbstractSettlement
{
    /** Priority of rights specified for users. */
    private static final int USER_PRIORITY = Integer.MAX_VALUE;

    /** Priority of rights specified for the group of all users of a wiki. */
    private static final int ALL_GROUP_PRIORITY = 0;

    /** Priority of rights specified for other groups. */
    private static final int GROUP_PRIORITY = ALL_GROUP_PRIORITY + 1;

    private static final String ALL_GROUP = "XWikiAllGroup";

    @Override
    protected SettledAccess settle(RightTable table, UserSecurityReference user, SettlementGroups groups,
        SettlementLevel level, Policies policies)
    {
        SettledAccess access = new SettledAccess();
        int[] priorities = new int[table.size()];
        long enabledRights = level.getEnabledRights();

        // Evaluate rules from current level
        for (long remaining = enabledRights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            for (SecurityRule rule : level.getRules()) {
                if (matchRight(rule, right, table)) {
                    resolveLevel(right, user, groups, rule, access, policies, priorities);
                    if (access.get(right) == RuleState.ALLOW) {
                        implyRights(table, right, access, enabledRights, policies, priorities);
                    }
                }
            }
        }

        return access;
    }

    private void implyRights(RightTable table, int right, SettledAccess access, long enabledRights,
        Policies policies, int[] priorities)
    {
        long impliedRights = table.getImpliedRights(right) & enabledRights;
        for (long remaining = impliedRights; remaining != 0; remaining &= remaining - 1) {
            int impliedRight = Long.numberOfTrailingZeros(remaining);
            // set the policies of the implied right to the policies of the original right
            policies.set(impliedRight, right);
            resolveConflict(RuleState.ALLOW, impliedRight, access, policies, priorities[right], priorities);
        }
    }

    private void resolveLevel(int right, UserSecurityReference user, SettlementGroups groups, SecurityRule rule,
        SettledAccess access, Policies policies, int[] priorities)
    {
        RuleState state = rule.getState();
        if (state == RuleState.UNDETERMINED) {
            return;
        }

        if (rule.match(user)) {
            resolveConflict(state, right, access, policies, USER_PRIORITY, priorities);
        } else {
            GroupSecurityReference group = getMatchingGroup(rule, groups);
            if (group != null) {
                resolveConflict(state, right, access, policies, getPriority(group), priorities);
            }
        }
    }

    private void resolveConflict(RuleState state, int right, SettledAccess access, Policies policies,
        int priority, int[] priorities)
    {
        RuleState current = access.get(right);
        if (current == RuleState.UNDETERMINED) {
            access.set(right, state);
            priorities[right] = priority;
        } else if (current != state) {
            if (priority > priorities[right]) {
                access.set(right, state);
                priorities[right] = priority;
            } else {
                access.set(right, policies.getTieResolutionPolicy(right));
            }
        }
    }

    private static int getPriority(GroupSecurityReference group)
    {
        return ALL_GROUP.equals(group.getName()) ? ALL_GROUP_PRIORITY : GROUP_PRIORITY;
    }
}

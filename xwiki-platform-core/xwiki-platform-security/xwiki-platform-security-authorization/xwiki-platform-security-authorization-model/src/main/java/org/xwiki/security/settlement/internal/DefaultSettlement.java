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

import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;

/**
 * The default settlement: within a level, user rules win over group rules, conflicts between rules of the same kind
 * are resolved by the tie resolution policy of the right, and an allow rule implicitly denies the right to everyone it
 * doesn't match.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class DefaultSettlement extends AbstractSettlement
{
    @Override
    protected SettledAccess settle(RightTable table, UserSecurityReference user, SettlementGroups groups,
        SettlementLevel level, Policies policies)
    {
        long enabledRights = level.getEnabledRights();
        // The rights set by a user rule, as a single element array so that it can be updated by the called methods.
        long[] fromUser = new long[1];
        long allowed = 0;

        SettledAccess access = new SettledAccess();

        // Evaluate rules from current entity
        for (long remaining = enabledRights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            for (SecurityRule rule : level.getRules()) {
                if (matchRight(rule, right, table)) {
                    if (rule.getState() == RuleState.ALLOW) {
                        allowed |= 1L << right;
                    }
                    resolveLevel(right, user, groups, rule, access, policies, fromUser);
                    if (access.get(right) == RuleState.ALLOW) {
                        implyRights(table, right, access, enabledRights, policies, fromUser);
                    }
                }
            }
        }

        // An allow means implicit deny for everyone else.
        for (long remaining = allowed; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            if (access.get(right) == RuleState.UNDETERMINED) {
                access.deny(right);
            }
        }

        return access;
    }

    private void implyRights(RightTable table, int right, SettledAccess access, long enabledRights,
        Policies policies, long[] fromUser)
    {
        long impliedRights = table.getImpliedRights(right) & enabledRights;
        boolean rightFromUser = isSet(fromUser[0], right);
        for (long remaining = impliedRights; remaining != 0; remaining &= remaining - 1) {
            int impliedRight = Long.numberOfTrailingZeros(remaining);
            // set the policies of the implied right to the policies of the original right
            policies.set(impliedRight, right);
            if (isSet(fromUser[0], impliedRight) == rightFromUser) {
                // Conflict Implied user/group right, user/group right
                resolveConflict(RuleState.ALLOW, impliedRight, access, policies);
            } else if (rightFromUser) {
                // Implied user right win over group right
                access.allow(impliedRight);
                fromUser[0] |= 1L << impliedRight;
            }
        }
    }

    private void resolveLevel(int right, UserSecurityReference user, SettlementGroups groups, SecurityRule rule,
        SettledAccess access, Policies policies, long[] fromUser)
    {
        RuleState state = rule.getState();

        if (state == RuleState.UNDETERMINED) {
            return;
        }

        if (rule.match(user)) {
            if (!isSet(fromUser[0], right)) {
                // User right win over group right
                access.set(right, state);
                fromUser[0] |= 1L << right;
            } else {
                // Conflict between user rights
                resolveConflict(state, right, access, policies);
            }
        } else if (!isSet(fromUser[0], right) && getMatchingGroup(rule, groups) != null) {
            // Conflict between group rights
            resolveConflict(state, right, access, policies);
        }
    }

    private void resolveConflict(RuleState state, int right, SettledAccess access, Policies policies)
    {
        RuleState current = access.get(right);
        if (current == RuleState.UNDETERMINED) {
            access.set(right, state);
        } else if (current != state) {
            access.set(right, policies.getTieResolutionPolicy(right));
        }
    }

    private static boolean isSet(long mask, int right)
    {
        return (mask & (1L << right)) != 0;
    }
}

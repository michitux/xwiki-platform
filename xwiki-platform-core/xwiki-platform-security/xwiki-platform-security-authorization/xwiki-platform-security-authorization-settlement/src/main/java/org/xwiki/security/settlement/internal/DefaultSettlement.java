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
 * The default settlement: within a level, user rules win over group rules, conflicts between rules of the same kind
 * are resolved by the tie resolution policy of the right, and an allow rule implicitly denies the right to everyone it
 * doesn't match.
 *
 * @param <R> the type of the rules
 * @param <U> the type of the user the access is settled for
 * @param <G> the type of the groups of the user
 * @version $Id$
 * @since 18.10.0RC1
 */
public class DefaultSettlement<R, U, G> extends AbstractSettlement<R, U, G>
{
    /**
     * @param adapter the adapter giving access to the rules
     */
    public DefaultSettlement(RuleAdapter<R, U, G> adapter)
    {
        super(adapter);
    }

    @Override
    protected SettledAccess settle(RightTable table, U user, Collection<G> groups, SettlementLevel<R> level,
        Policies policies)
    {
        long enabledRights = level.getEnabledRights();
        // The rights set by a user rule, as a single element array so that it can be updated by the called methods.
        long[] fromUser = new long[1];
        long allowed = 0;

        SettledAccess access = new SettledAccess();

        // Evaluate rules from current entity
        for (long remaining = enabledRights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            for (R rule : level.getRules()) {
                if (this.adapter.matchRight(rule, right)) {
                    if (this.adapter.getState(rule) == AccessState.ALLOW) {
                        allowed |= 1L << right;
                    }
                    resolveLevel(right, user, groups, rule, access, policies, fromUser);
                    if (access.get(right) == AccessState.ALLOW) {
                        implyRights(table, right, access, enabledRights, policies, fromUser);
                    }
                }
            }
        }

        // An allow means implicit deny for everyone else.
        for (long remaining = allowed; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            if (access.get(right) == AccessState.UNDETERMINED) {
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
                resolveConflict(AccessState.ALLOW, impliedRight, access, policies);
            } else if (rightFromUser) {
                // Implied user right win over group right
                access.allow(impliedRight);
                fromUser[0] |= 1L << impliedRight;
            }
        }
    }

    private void resolveLevel(int right, U user, Collection<G> groups, R rule, SettledAccess access,
        Policies policies, long[] fromUser)
    {
        AccessState state = this.adapter.getState(rule);

        if (state == AccessState.UNDETERMINED) {
            return;
        }

        if (this.adapter.matchUser(rule, user)) {
            if (!isSet(fromUser[0], right)) {
                // User right win over group right
                access.set(right, state);
                fromUser[0] |= 1L << right;
            } else {
                // Conflict between user rights
                resolveConflict(state, right, access, policies);
            }
        } else if (!isSet(fromUser[0], right)) {
            for (G group : groups) {
                if (this.adapter.matchGroup(rule, group)) {
                    // Conflict between group rights
                    resolveConflict(state, right, access, policies);
                    break;
                }
            }
        }
    }

    private void resolveConflict(AccessState state, int right, SettledAccess access, Policies policies)
    {
        AccessState current = access.get(right);
        if (current == AccessState.UNDETERMINED) {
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

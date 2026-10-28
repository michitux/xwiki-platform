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
import java.util.function.ToIntFunction;

/**
 * A settlement where, within a level, the rule with the highest priority wins: user rules have the highest priority,
 * and each group has the priority given by a function; conflicts between rules of the same priority are resolved by
 * the tie resolution policy of the right. Unlike the {@link DefaultSettlement}, an allow doesn't implicitly deny the
 * right to everyone else.
 *
 * @param <R> the type of the rules
 * @param <U> the type of the user the access is settled for
 * @param <G> the type of the groups of the user
 * @version $Id$
 * @since 18.10.0RC1
 */
public class PrioritizingSettlement<R, U, G> extends AbstractSettlement<R, U, G>
{
    /** Priority of rights specified for users. */
    private static final int USER_PRIORITY = Integer.MAX_VALUE;

    private final ToIntFunction<G> groupPriority;

    /**
     * @param adapter the adapter giving access to the rules
     * @param groupPriority the priority of the rules matching a group, lower than {@link Integer#MAX_VALUE}
     */
    public PrioritizingSettlement(RuleAdapter<R, U, G> adapter, ToIntFunction<G> groupPriority)
    {
        super(adapter);
        this.groupPriority = groupPriority;
    }

    @Override
    protected SettledAccess settle(RightTable table, U user, Collection<G> groups, SettlementLevel<R> level,
        Policies policies)
    {
        SettledAccess access = new SettledAccess();
        int[] priorities = new int[table.size()];
        long enabledRights = level.getEnabledRights();

        // Evaluate rules from current level
        for (long remaining = enabledRights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            for (R rule : level.getRules()) {
                if (this.adapter.matchRight(rule, right)) {
                    resolveLevel(right, user, groups, rule, access, policies, priorities);
                    if (access.get(right) == AccessState.ALLOW) {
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
            resolveConflict(AccessState.ALLOW, impliedRight, access, policies, priorities[right], priorities);
        }
    }

    private void resolveLevel(int right, U user, Collection<G> groups, R rule, SettledAccess access,
        Policies policies, int[] priorities)
    {
        AccessState state = this.adapter.getState(rule);
        if (state == AccessState.UNDETERMINED) {
            return;
        }

        if (this.adapter.matchUser(rule, user)) {
            resolveConflict(state, right, access, policies, USER_PRIORITY, priorities);
        } else {
            for (G group : groups) {
                if (this.adapter.matchGroup(rule, group)) {
                    resolveConflict(state, right, access, policies, this.groupPriority.applyAsInt(group),
                        priorities);
                    break;
                }
            }
        }
    }

    private void resolveConflict(AccessState state, int right, SettledAccess access, Policies policies,
        int priority, int[] priorities)
    {
        AccessState current = access.get(right);
        if (current == AccessState.UNDETERMINED) {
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
}

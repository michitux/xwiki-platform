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
import java.util.List;

/**
 * Selects the rules of a level that can affect the settled state of a set of evaluated rights, so that the rules that
 * can't (e.g., the {@code creator} rule XWiki adds on every document) don't need to be indexed.
 * <p>
 * A rule is relevant if it matches an evaluated right, or if it matches a right that directly implies an evaluated
 * right and either is an allow rule or the level has an allow rule for that right. A deny of an implying right can only
 * matter by preventing the right from becoming allowed at that level, which is what triggers the implication; with no
 * allow rule for it at that level, it changes nothing for the evaluated rights. Implication isn't transitive, so rights
 * that only indirectly imply an evaluated right don't matter.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RuleRelevance
{
    private final RightTable table;

    private final long evaluatedRights;

    /**
     * @param table the descriptions of the rights
     * @param evaluatedRights the rights whose settled state must not change, as a mask of {@link RightTable} indexes
     */
    public RuleRelevance(RightTable table, long evaluatedRights)
    {
        this.table = table;
        this.evaluatedRights = evaluatedRights;
    }

    /**
     * @param <R> the type of the rules
     * @param adapter the adapter giving access to the rules (only the rights and states are accessed)
     * @param enabledRights the rights enabled at the level, as a mask of {@link RightTable} indexes
     * @param rules the rules of the level
     * @return the relevant rules, in their original order
     */
    public <R> List<R> filter(RuleAdapter<R, ?, ?> adapter, long enabledRights, Collection<R> rules)
    {
        long directRights = this.evaluatedRights & enabledRights;
        long implyingRights = 0;
        for (long remaining = enabledRights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            if ((this.table.getImpliedRights(right) & directRights) != 0) {
                implyingRights |= 1L << right;
            }
        }

        // The implying rights that are allowed by a rule of the level.
        long allowedImplyingRights = 0;
        for (R rule : rules) {
            if (adapter.getState(rule) == AccessState.ALLOW) {
                allowedImplyingRights |= matchedRights(adapter, rule, implyingRights);
            }
        }

        List<R> relevantRules = new ArrayList<>();
        for (R rule : rules) {
            if (matchedRights(adapter, rule, directRights) != 0
                || (matchedRights(adapter, rule, implyingRights & allowedImplyingRights) != 0)) {
                relevantRules.add(rule);
            }
        }

        return relevantRules;
    }

    private <R> long matchedRights(RuleAdapter<R, ?, ?> adapter, R rule, long rights)
    {
        long matched = 0;
        for (long remaining = rights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            if (adapter.matchRight(rule, right)) {
                matched |= 1L << right;
            }
        }

        return matched;
    }
}

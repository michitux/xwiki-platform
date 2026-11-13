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
package org.xwiki.search.solr.internal.rightsfilter.contract;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.settlement.internal.AbstractSettlement;
import org.xwiki.security.settlement.internal.RightTable;

/**
 * Selects the rules of a level that are indexed for the search core, leaving out rules that can't affect the view
 * right in practice, e.g., the {@code creator} rule XWiki adds on every document, which would otherwise make every
 * document an entity of its own in the search core.
 * <p>
 * A rule is kept if it matches view, or if it matches a right that directly implies view and either is an allow rule
 * or the level has an allow rule for that right. A deny of an implying right can only matter by preventing the right
 * from becoming allowed at that level, which is what triggers the implication; with no allow rule for it at that level,
 * it changes nothing for view.
 * <p>
 * This isn't exact: an allowed right also passes its policies to the rights it implies, which can change view at more
 * specific levels, e.g., through {@code creator}, which implies {@code delete}. Experiments with random hierarchies
 * found such cases (69 to 88 per million), and in all of them leaving the rules out only hides documents that the view
 * right allows, never the reverse. XWiki checks the view right of the displayed results anyway.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RuleRelevance
{
    private final RightTable table;

    private final int view;

    /**
     * @param table the registered rights
     */
    public RuleRelevance(RightTable table)
    {
        this.table = table;
        this.view = table.indexOf(ViewRights.VIEW);
    }

    /**
     * @param enabledRights the rights enabled at the level, as a mask of {@link RightTable} indexes
     * @param rules the rules of the level
     * @return the relevant rules, in their original order
     */
    public List<SecurityRule> filter(long enabledRights, Collection<SecurityRule> rules)
    {
        long directRights = this.view >= 0 ? (1L << this.view) & enabledRights : 0;
        long implyingRights = 0;
        for (long remaining = enabledRights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            if ((this.table.getImpliedRights(right) & directRights) != 0) {
                implyingRights |= 1L << right;
            }
        }
        // The implying rights that are allowed by a rule of the level.
        long allowedImplyingRights = 0;
        for (SecurityRule rule : rules) {
            if (rule.getState() == RuleState.ALLOW) {
                allowedImplyingRights |= matchedRights(rule, implyingRights);
            }
        }
        List<SecurityRule> relevantRules = new ArrayList<>();
        for (SecurityRule rule : rules) {
            if (matchedRights(rule, directRights) != 0
                || matchedRights(rule, implyingRights & allowedImplyingRights) != 0) {
                relevantRules.add(rule);
            }
        }
        return relevantRules;
    }

    private long matchedRights(SecurityRule rule, long rights)
    {
        long matched = 0;
        for (long remaining = rights; remaining != 0; remaining &= remaining - 1) {
            int right = Long.numberOfTrailingZeros(remaining);
            if (AbstractSettlement.matchRight(rule, right, this.table)) {
                matched |= 1L << right;
            }
        }
        return matched;
    }
}

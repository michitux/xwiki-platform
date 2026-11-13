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
package org.xwiki.search.solr.internal.rightsfilter;

import java.util.List;

import org.xwiki.search.solr.internal.rightsfilter.contract.ClauseRight;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsTableCodec;
import org.xwiki.search.solr.internal.rightsfilter.contract.RuleToken;
import org.xwiki.search.solr.internal.rightsfilter.contract.ViewRights;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.settlement.internal.SettlementLevel;

/**
 * Checks that the libraries of the core provide everything the filter needs, by decoding a clause and a rule and
 * settling the access once. Run when the filter is loaded, so that a missing library makes the filter unavailable
 * (XWiki then checks the results itself) instead of failing every query.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
final class LibraryCheck
{
    private static final String SAMPLE_USER = EntityKeys.MAIN_WIKI_KEY + "XWiki/User";

    private LibraryCheck()
    {
    }

    /**
     * @throws LinkageError if a class is missing or incompatible
     */
    static void run()
    {
        RightsRequester requester = new RightsRequester(new RightsClause(SAMPLE_USER, List.of(SAMPLE_USER),
            RightsTableCodec.encode(List.of(new ClauseRight(ViewRights.VIEW, RuleState.ALLOW, RuleState.DENY, true,
                null))), RightsFilterContract.SETTLEMENT_DEFAULT), EntityKeys::getDocumentReference);
        SecurityRule rule = RuleToken.decode(EntityKeys.MAIN_WIKI_KEY + "|0|acl|1|A|view|" + SAMPLE_USER + '|')
            .toRule(EntityKeys::getDocumentReference);
        requester.getSettlement().settle(requester.getRights(), requester.getUser(), requester.getGroups(),
            List.of(new SettlementLevel(requester.getRights().getAllRights(), List.of(rule))), false);
    }
}

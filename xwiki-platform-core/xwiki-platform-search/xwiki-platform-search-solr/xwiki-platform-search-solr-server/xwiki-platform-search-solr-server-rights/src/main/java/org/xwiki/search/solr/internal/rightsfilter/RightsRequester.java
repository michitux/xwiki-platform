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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsTableCodec;
import org.xwiki.search.solr.internal.rightsfilter.contract.ViewRights;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.settlement.internal.AbstractSettlement;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.SettlementGroups;

/**
 * The user a query is filtered for, decoded once from the clause of the filter: the user and its groups as security
 * references, the rights and the settlement.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsRequester
{
    /** The security reference of the main wiki, the root of the hierarchy. */
    private static final SecurityReference MAIN_WIKI = new SecurityReference(new WikiReference(EntityKeys.MAIN_WIKI));

    private final UserSecurityReference user;

    private final SettlementGroups groups;

    private final RightTable rights;

    private final int view;

    private final AbstractSettlement settlement;

    private final String settlementKey;

    private final String cacheKey;

    private final String description;

    /**
     * @param clause the clause of the filter
     * @param subjects gives the reference of a user or group from its key, sharing the instances of the rules when
     *     possible
     * @throws IllegalArgumentException if the clause is invalid
     */
    public RightsRequester(RightsClause clause, Function<String, DocumentReference> subjects)
    {
        this.user = new UserSecurityReference(clause.getUser() != null ? subjects.apply(clause.getUser()) : null,
            MAIN_WIKI);
        List<GroupSecurityReference> groupReferences = new ArrayList<>(clause.getGroups().size());
        for (String group : clause.getGroups()) {
            groupReferences.add(new GroupSecurityReference(subjects.apply(group), MAIN_WIKI));
        }
        this.groups = new SettlementGroups(groupReferences);
        this.rights = new RightTable(RightsTableCodec.decode(clause.getRights()));
        this.view = this.rights.indexOf(ViewRights.VIEW);
        this.settlement = RightsClause.getSettlement(clause.getSettlement());
        this.settlementKey = clause.getSettlement() + ' ' + clause.getRights();
        this.cacheKey = digest(clause.encode());
        this.description = "user=" + clause.getUser() + ", groups=" + clause.getGroups().size();
    }

    private static String digest(String value)
    {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform supports SHA-256.
            throw new IllegalStateException(e);
        }
    }

    /**
     * @return the user, whose original reference is {@code null} for the guest user
     */
    public UserSecurityReference getUser()
    {
        return this.user;
    }

    /**
     * @return all the groups of the user
     */
    public SettlementGroups getGroups()
    {
        return this.groups;
    }

    /**
     * @return the rights evaluated by the settlement
     */
    public RightTable getRights()
    {
        return this.rights;
    }

    /**
     * @return the index of the view right in {@link #getRights()}, or -1 if it's missing
     */
    public int getView()
    {
        return this.view;
    }

    /**
     * @return the settlement
     */
    public AbstractSettlement getSettlement()
    {
        return this.settlement;
    }

    /**
     * @return identifies what the levels of the hierarchy of an entity depend on besides the entities: the rights and
     *     the settlement
     */
    public String getSettlementKey()
    {
        return this.settlementKey;
    }

    /**
     * @return identifies everything the verdicts of the requester depend on besides the entities: a digest of the
     *     clause
     */
    public String getCacheKey()
    {
        return this.cacheKey;
    }

    /**
     * @param entity an entity
     * @return {@code true} if the rights that no rule decides are denied to the requester on the entity
     */
    public boolean isDenyUndetermined(RightsEntity entity)
    {
        return AbstractSettlement.isDenyUndetermined(this.user, entity.getWikiReference());
    }

    @Override
    public boolean equals(Object obj)
    {
        return obj instanceof RightsRequester && this.cacheKey.equals(((RightsRequester) obj).cacheKey);
    }

    @Override
    public int hashCode()
    {
        return this.cacheKey.hashCode();
    }

    @Override
    public String toString()
    {
        return this.description;
    }
}

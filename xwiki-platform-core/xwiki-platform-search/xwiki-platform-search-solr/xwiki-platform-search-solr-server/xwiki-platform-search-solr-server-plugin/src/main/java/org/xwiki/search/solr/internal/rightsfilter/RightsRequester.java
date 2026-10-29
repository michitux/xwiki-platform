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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.RightTableCodec;
import org.xwiki.security.settlement.internal.StringListCodec;
import org.xwiki.security.settlement.internal.UserGroups;

/**
 * The user for whom a query is filtered, as XWiki sends it with the query: the user, all of its groups (in every wiki
 * of the search), the main wiki and the registered rights. All of it is data supplied with the request, so the
 * {@link #getCacheKey() cache key} of the verdicts covers everything they depend on (besides the indexed rules).
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsRequester
{
    private final String user;

    private final String userWikiKey;

    private final List<String> groups;

    private final UserGroups<String> userGroups;

    private final String mainWikiKey;

    private final String encodedRights;

    private final RightTable rights;

    private final String cacheKey;

    private final String settlementKey;

    private final boolean global;

    /**
     * @param user the serialized reference of the user, {@code null} or empty for the guest user
     * @param encodedGroups the serialized references of all the groups of the user, encoded with
     *     {@link StringListCodec}
     * @param mainWikiKey the key of the main wiki
     * @param encodedRights the registered rights, encoded with {@link RightTableCodec}
     * @throws IllegalArgumentException if a value can't be decoded
     */
    public RightsRequester(String user, String encodedGroups, String mainWikiKey, String encodedRights)
    {
        this.user = user == null || user.isEmpty() ? null : user;
        this.userWikiKey = this.user != null ? EntityKeys.getWikiKey(this.user) : null;
        List<String> sortedGroups =
            new ArrayList<>(encodedGroups == null ? List.of() : StringListCodec.decode(encodedGroups));
        Collections.sort(sortedGroups);
        this.groups = Collections.unmodifiableList(sortedGroups);
        this.userGroups = new UserGroups<>(this.groups, Function.identity());
        this.mainWikiKey = Objects.requireNonNull(mainWikiKey, "The main wiki is mandatory");
        this.encodedRights = Objects.requireNonNull(encodedRights, "The rights are mandatory");
        this.rights = RightTableCodec.decode(encodedRights);
        List<String> keyParts = new ArrayList<>();
        keyParts.add(this.user == null ? "" : this.user);
        keyParts.add(this.mainWikiKey);
        keyParts.add(this.encodedRights);
        keyParts.add(StringListCodec.encode(this.groups));
        this.cacheKey = StringListCodec.encode(keyParts);
        this.settlementKey = StringListCodec.encode(List.of(this.mainWikiKey, this.encodedRights));
        this.global = this.user == null || this.mainWikiKey.equals(this.userWikiKey);
    }

    /**
     * @return the serialized reference of the user, {@code null} for the guest user
     */
    public String getUser()
    {
        return this.user;
    }

    /**
     * @return the serialized references of all the groups of the user, sorted
     */
    public List<String> getGroups()
    {
        return this.groups;
    }

    /**
     * @return the groups of the user for the settlement, indexed on first use
     */
    public UserGroups<String> getUserGroups()
    {
        return this.userGroups;
    }

    /**
     * @return the key of the main wiki
     */
    public String getMainWikiKey()
    {
        return this.mainWikiKey;
    }

    /**
     * @return a string covering the data of the requester that the levels of the settlement depend on: the main wiki
     *     and the registered rights
     */
    public String getSettlementKey()
    {
        return this.settlementKey;
    }

    /**
     * @return the registered rights
     */
    public RightTable getRights()
    {
        return this.rights;
    }

    /**
     * @return {@code true} if the user belongs to the main wiki (the guest user does)
     */
    public boolean isGlobal()
    {
        return this.global;
    }

    /**
     * @param wikiKey the key of the wiki of an entity
     * @return {@code true} if the rights that no rule decides are denied on the entity, which is the case for the
     *     local users of another wiki
     */
    public boolean isDenyUndetermined(String wikiKey)
    {
        return !this.global && !wikiKey.equals(this.userWikiKey);
    }

    /**
     * @return a string covering all the data of the requester, to identify its cached verdicts and its queries
     */
    public String getCacheKey()
    {
        return this.cacheKey;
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
        return "user=" + this.user + ", groups=" + this.groups;
    }
}

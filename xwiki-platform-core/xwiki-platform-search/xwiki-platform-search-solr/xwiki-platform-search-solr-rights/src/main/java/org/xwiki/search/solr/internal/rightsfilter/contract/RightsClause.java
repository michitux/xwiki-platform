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
import java.util.TreeSet;
import java.util.function.Function;

import org.xwiki.security.settlement.internal.AbstractSettlement;
import org.xwiki.security.settlement.internal.DefaultSettlement;
import org.xwiki.security.settlement.internal.PrioritizingSettlement;

/**
 * The clause of the rights filter added by XWiki to a search query: {@code {!xwikirights f=1 user=... groups=...
 * rights=... settlement=...}}. The user and groups are keys (see {@link EntityKeys}), the groups being all the groups
 * of the user, comma separated and sorted, and the rights are encoded with {@link RightsTableCodec}. None of the values
 * needs quoting.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsClause
{
    private static final String LIST_SEPARATOR = ",";

    private static final String START = "{!" + RightsFilterContract.PARSER + ' ';

    private final String user;

    private final List<String> groups;

    private final String rights;

    private final String settlement;

    /**
     * @param user the key of the user, {@code null} for the guest user
     * @param groups the keys of all the groups of the user
     * @param rights the encoded rights (see {@link RightsTableCodec})
     * @param settlement the name of the settlement
     */
    public RightsClause(String user, Collection<String> groups, String rights, String settlement)
    {
        this.user = user;
        this.groups = List.copyOf(new TreeSet<>(groups));
        this.rights = rights;
        this.settlement = settlement;
    }

    /**
     * @param parameters gives the value of each parameter of a clause, {@code null} when it's missing
     * @return {@code true} if the clause only asks whether the filter is available
     * @throws IllegalArgumentException if the format version isn't supported
     */
    public static boolean isProbe(Function<String, String> parameters)
    {
        checkVersion(parameters);
        return Boolean.parseBoolean(parameters.apply(RightsFilterContract.PARAM_PROBE));
    }

    /**
     * @param parameters gives the value of each parameter of a clause, {@code null} when it's missing
     * @return the clause
     * @throws IllegalArgumentException if the clause is invalid or its format version isn't supported
     */
    public static RightsClause decode(Function<String, String> parameters)
    {
        checkVersion(parameters);
        String user = parameters.apply(RightsFilterContract.PARAM_USER);
        if (user != null && (user.isEmpty() || !EntityKeys.isDocument(user))) {
            throw new IllegalArgumentException("Invalid user [" + user + "]");
        }
        String groups = parameters.apply(RightsFilterContract.PARAM_GROUPS);
        String rights = parameters.apply(RightsFilterContract.PARAM_RIGHTS);
        if (rights == null || rights.isEmpty()) {
            throw new IllegalArgumentException("Missing rights");
        }
        String settlement = parameters.apply(RightsFilterContract.PARAM_SETTLEMENT);
        if (getSettlement(settlement) == null) {
            throw new IllegalArgumentException("Unknown settlement [" + settlement + "]");
        }
        return new RightsClause(user,
            groups == null || groups.isEmpty() ? List.of() : List.of(groups.split(LIST_SEPARATOR, -1)), rights,
            settlement);
    }

    private static void checkVersion(Function<String, String> parameters)
    {
        String version = parameters.apply(RightsFilterContract.PARAM_VERSION);
        if (!String.valueOf(RightsFilterContract.FORMAT_VERSION).equals(version)) {
            throw new IllegalArgumentException("Unsupported format version [" + version + "], expected ["
                + RightsFilterContract.FORMAT_VERSION + "]");
        }
    }

    /**
     * @param name the name of a settlement
     * @return the settlement, or {@code null} if it's unknown
     */
    public static AbstractSettlement getSettlement(String name)
    {
        if (RightsFilterContract.SETTLEMENT_DEFAULT.equals(name)) {
            return new DefaultSettlement();
        } else if (RightsFilterContract.SETTLEMENT_PRIORITIZING.equals(name)) {
            return new PrioritizingSettlement();
        }
        return null;
    }

    /**
     * @return a clause that only asks whether the filter is available
     */
    public static String probe()
    {
        return START + RightsFilterContract.PARAM_VERSION + '='
            + RightsFilterContract.FORMAT_VERSION + ' ' + RightsFilterContract.PARAM_PROBE + "=true}";
    }

    /**
     * @return the clause, to be used as a filter query
     */
    public String encode()
    {
        List<String> parameters = new ArrayList<>();
        parameters.add(RightsFilterContract.PARAM_VERSION + '=' + RightsFilterContract.FORMAT_VERSION);
        if (this.user != null) {
            parameters.add(RightsFilterContract.PARAM_USER + '=' + this.user);
        }
        if (!this.groups.isEmpty()) {
            parameters.add(RightsFilterContract.PARAM_GROUPS + '=' + String.join(LIST_SEPARATOR, this.groups));
        }
        parameters.add(RightsFilterContract.PARAM_RIGHTS + '=' + this.rights);
        parameters.add(RightsFilterContract.PARAM_SETTLEMENT + '=' + this.settlement);
        return START + String.join(" ", parameters) + '}';
    }

    /**
     * @return the key of the user, {@code null} for the guest user
     */
    public String getUser()
    {
        return this.user;
    }

    /**
     * @return the keys of all the groups of the user, sorted
     */
    public List<String> getGroups()
    {
        return this.groups;
    }

    /**
     * @return the encoded rights (see {@link RightsTableCodec})
     */
    public String getRights()
    {
        return this.rights;
    }

    /**
     * @return the name of the settlement
     */
    public String getSettlement()
    {
        return this.settlement;
    }
}

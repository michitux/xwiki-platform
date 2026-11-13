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

/**
 * The names shared by XWiki and the rights filter of the Solr search core: indexed fields, query parser, clause
 * parameters and settlements.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsFilterContract
{
    /**
     * The version of the format of the clause and of the indexed rules. A search core rejects a clause with another
     * version, so that XWiki falls back to checking the view right of the results itself.
     */
    public static final int FORMAT_VERSION = 1;

    /** The name of the query parser of the rights filter: {@code {!xwikirights ...}}. */
    public static final String PARSER = "xwikirights";

    /** The field holding the key of the document of each row (see {@link EntityKeys}), without locale. */
    public static final String FIELD_DOC_REF = "docref";

    /**
     * The field holding the rules declared by a document (see {@link RuleToken}), on the row of its default locale.
     */
    public static final String FIELD_ACL_RULES = "acl_rules";

    /** The clause parameter holding {@link #FORMAT_VERSION}. */
    public static final String PARAM_VERSION = "f";

    /** The clause parameter holding the key of the user, absent for the guest user. */
    public static final String PARAM_USER = "user";

    /** The clause parameter holding the keys of all the groups of the user. */
    public static final String PARAM_GROUPS = "groups";

    /** The clause parameter holding the rights (see {@link RightsTableCodec}). */
    public static final String PARAM_RIGHTS = "rights";

    /** The clause parameter holding the name of the settlement. */
    public static final String PARAM_SETTLEMENT = "settlement";

    /**
     * The clause parameter asking whether the filter is available, without filtering anything. Such a clause only
     * holds the version.
     */
    public static final String PARAM_PROBE = "probe";

    /** The name of the default settlement. */
    public static final String SETTLEMENT_DEFAULT = "default";

    /** The name of the settlement where rules have priorities. */
    public static final String SETTLEMENT_PRIORITIZING = "prioritizing";

    /**
     * The start of the message of the error returned when the rights filter isn't available in the search core, e.g.,
     * because the core runs on a Java version older than XWiki's.
     */
    public static final String UNAVAILABLE = "XWiki rights filter unavailable";

    private RightsFilterContract()
    {
    }
}

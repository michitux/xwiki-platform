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

import org.apache.lucene.search.Query;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.search.QParser;
import org.apache.solr.search.QParserPlugin;
import org.apache.solr.search.SyntaxError;

/**
 * Parses the {@code {!xwikirights}} filter, which keeps only the rows the given user may view. The user is described
 * by local parameters only, never by other request parameters, so that nothing outside the filter clause can change
 * it:
 * <ul>
 * <li>{@code user}: the serialized reference of the user, empty for the guest user;</li>
 * <li>{@code groups}: all the groups of the user in every wiki of the search, as a list encoded with XWiki's
 * {@code StringListCodec};</li>
 * <li>{@code mainWiki}: the key of the main wiki ({@code wikiId:});</li>
 * <li>{@code rights}: the registered rights, encoded with XWiki's {@code RightTableCodec}.</li>
 * </ul>
 * The filter is always a post filter: it runs on the documents matched by the query and the other filters, before
 * they are collected, so results, counts and facets only consider viewable documents.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class XWikiRightsQParserPlugin extends QParserPlugin
{
    /** The name of the parser. */
    public static final String NAME = "xwikirights";

    /** The local parameter holding the user. */
    public static final String USER = "user";

    /** The local parameter holding the groups of the user. */
    public static final String GROUPS = "groups";

    /** The local parameter holding the main wiki key. */
    public static final String MAIN_WIKI = "mainWiki";

    /** The local parameter holding the encoded rights. */
    public static final String RIGHTS = "rights";

    @Override
    public QParser createParser(String qstr, SolrParams localParams, SolrParams params, SolrQueryRequest req)
    {
        return new QParser(qstr, localParams, params, req)
        {
            @Override
            public Query parse() throws SyntaxError
            {
                SolrParams local = getLocalParams();
                if (local == null) {
                    throw new SyntaxError("The xwikirights filter requires local parameters");
                }

                try {
                    return new XWikiRightsQuery(new RightsRequester(local.get(USER), local.get(GROUPS),
                        local.get(MAIN_WIKI), local.get(RIGHTS)));
                } catch (IllegalArgumentException | NullPointerException e) {
                    throw new SyntaxError("Invalid xwikirights filter: " + e.getMessage(), e);
                }
            }
        };
    }
}

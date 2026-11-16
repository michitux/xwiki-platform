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

import java.util.function.Consumer;

import org.apache.lucene.search.Query;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.core.CloseHook;
import org.apache.solr.core.SolrCore;
import org.apache.solr.request.SolrQueryRequest;
import org.apache.solr.search.QParser;
import org.apache.solr.search.QParserPlugin;
import org.apache.solr.search.SyntaxError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Parses the {@code {!xwikirights ...}} filter, which keeps only the rows the user of the query may view. The user is
 * described by local parameters only, never by other request parameters, so that nothing outside the filter clause can
 * change it. The format of the clause is defined by XWiki's {@code RightsClause}.
 * <p>
 * Each core has its own instance of the parser, which owns the {@link RightsFilter} of the core: it creates it when
 * it's first needed (see {@link RightsFilters#create(int, long)}) and releases it when the core closes. When the
 * filter is unavailable, parsing the clause fails with an error starting with {@value RightsFilters#UNAVAILABLE}.
 * <p>
 * The filter is always a post filter: it runs on the documents matched by the query and the other filters, before
 * they are collected, so results, counts and facets only consider viewable documents.
 * <p>
 * The optional argument {@value #VERDICT_CACHE_SIZE_ARGUMENT} is the maximum size in MB of the verdicts cached by the
 * filter for the users of the queries. By default, the cache can use a tenth of the maximum heap size.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class XWikiRightsQParserPlugin extends QParserPlugin
{
    /** The name of the parser. */
    public static final String NAME = "xwikirights";

    /** The argument holding the maximum size in MB of the cached verdicts. */
    public static final String VERDICT_CACHE_SIZE_ARGUMENT = "verdictCacheMaxRamMB";

    private static final Logger LOGGER = LoggerFactory.getLogger(XWikiRightsQParserPlugin.class);

    private static final long BYTES_PER_MB = 1024L * 1024L;

    private long verdictCacheSize = -1;

    /** The filter of the core, or the reason why it's unavailable; {@code null} until it's first needed. */
    private Object filter;

    @Override
    public void init(NamedList<?> args)
    {
        try {
            this.verdictCacheSize = getVerdictCacheSize(args);
        } catch (IllegalArgumentException e) {
            LOGGER.warn("{}, using the default size", e.getMessage());
        }
    }

    /**
     * @param args the arguments of the parser
     * @return the maximum size in bytes of the cached verdicts, or -1 for the default size
     * @throws IllegalArgumentException if the size is invalid
     */
    static long getVerdictCacheSize(NamedList<?> args)
    {
        Object value = args != null ? args.get(VERDICT_CACHE_SIZE_ARGUMENT) : null;
        String size = value != null ? value.toString().trim() : "";
        if (size.isEmpty()) {
            return -1;
        }
        long megabytes;
        try {
            megabytes = Long.parseLong(size);
        } catch (NumberFormatException e) {
            megabytes = 0;
        }
        if (megabytes <= 0) {
            throw new IllegalArgumentException(String.format("Invalid value [%s] for [%s], expected a positive number "
                + "of MB", size, VERDICT_CACHE_SIZE_ARGUMENT));
        }
        return megabytes * BYTES_PER_MB;
    }

    /**
     * @return the maximum size in bytes of the cached verdicts, or -1 for the default size
     */
    long getVerdictCacheSize()
    {
        return this.verdictCacheSize;
    }

    /**
     * @param core the core of the parser
     * @return the filter of the core, or {@code null} if it's unavailable (see {@link #getUnavailableReason()})
     */
    public RightsFilter getFilter(SolrCore core)
    {
        return getFilter(core.getName(), rightsFilter -> core.addCloseHook(new CloseHook()
        {
            @Override
            public void preClose(SolrCore closingCore)
            {
                rightsFilter.close();
            }
        }));
    }

    /**
     * @param coreName the name of the core of the parser
     * @param onCreate called with the filter when it's created, to release it when the core closes
     * @return the filter of the core, or {@code null} if it's unavailable
     */
    synchronized RightsFilter getFilter(String coreName, Consumer<RightsFilter> onCreate)
    {
        if (this.filter == null) {
            this.filter = RightsFilters.create(Runtime.version().feature(), this.verdictCacheSize);
            if (this.filter instanceof RightsFilter) {
                onCreate.accept((RightsFilter) this.filter);
            } else {
                LOGGER.warn("{} in core [{}]: {}. XWiki checks the view right of the search results itself, "
                    + "which can make results, counts and facets inaccurate.", RightsFilters.UNAVAILABLE, coreName,
                    this.filter);
            }
        }
        return this.filter instanceof RightsFilter ? (RightsFilter) this.filter : null;
    }

    /**
     * @return the reason why the filter of the core is unavailable, or {@code null} if it's available or wasn't
     *     needed yet
     */
    public synchronized String getUnavailableReason()
    {
        return this.filter instanceof String ? (String) this.filter : null;
    }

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
                RightsFilter rightsFilter = getFilter(getReq().getCore());
                if (rightsFilter == null) {
                    throw new SyntaxError(RightsFilters.UNAVAILABLE + ": " + getUnavailableReason());
                }
                return rightsFilter.parse(local);
            }
        };
    }
}

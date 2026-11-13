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

import org.apache.solr.common.util.NamedList;
import org.apache.solr.core.AbstractSolrEventListener;
import org.apache.solr.core.SolrCore;
import org.apache.solr.search.SolrIndexSearcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Prepares the {@link RightsFilter} of the core for each new searcher, before Solr registers it, so that queries never
 * prepare anything. Must be registered for both the {@code firstSearcher} and the {@code newSearcher} events.
 * <p>
 * The optional argument {@value #VERDICT_CACHE_SIZE_ARGUMENT} is the maximum size in MB of the verdicts cached by the
 * filter for the users of the queries. It's taken into account when the filter of the core is created, i.e., by the
 * {@code firstSearcher} listener. By default, the cache can use a tenth of the maximum heap size.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class XWikiRightsSearcherListener extends AbstractSolrEventListener
{
    /** The argument holding the maximum size in MB of the cached verdicts. */
    public static final String VERDICT_CACHE_SIZE_ARGUMENT = "verdictCacheMaxRamMB";

    private static final Logger LOGGER = LoggerFactory.getLogger(XWikiRightsSearcherListener.class);

    private static final long BYTES_PER_MB = 1024L * 1024L;

    /**
     * @param core the core
     */
    public XWikiRightsSearcherListener(SolrCore core)
    {
        super(core);
    }

    /**
     * @param args the arguments of the listener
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

    @Override
    public void newSearcher(SolrIndexSearcher newSearcher, SolrIndexSearcher currentSearcher)
    {
        long size;
        try {
            size = getVerdictCacheSize(getArgs());
        } catch (IllegalArgumentException e) {
            LOGGER.warn("{}, using the default size", e.getMessage());
            size = -1;
        }
        RightsFilter filter = RightsFilters.get(getCore(), size);
        if (filter != null) {
            filter.prepare(newSearcher);
        }
    }
}

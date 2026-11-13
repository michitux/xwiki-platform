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

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import org.apache.solr.core.CloseHook;
import org.apache.solr.core.SolrCore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives the {@link RightsFilter} of each core. The filter is implemented by a module that needs the Java version of
 * XWiki: on an older Java version, or when that module or its dependencies are missing from the {@code lib/}
 * directory of the core, the filter is unavailable. The core still works, the {@code {!xwikirights ...}} clause fails
 * with an error starting with {@value #UNAVAILABLE}, and XWiki then checks the view right of the results itself.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsFilters
{
    /**
     * The start of the message of the error of a clause when the filter is unavailable. Must be the same as XWiki's
     * {@code RightsFilterContract.UNAVAILABLE}, which this module can't use since it's compiled for an older Java
     * version.
     */
    public static final String UNAVAILABLE = "XWiki rights filter unavailable";

    /** The Java version (feature release) needed by the implementation of the filter. */
    static final int REQUIRED_JAVA_VERSION = 21;

    /** The class implementing the filter. */
    static final String IMPLEMENTATION = "org.xwiki.search.solr.internal.rightsfilter.DefaultRightsFilter";

    private static final Logger LOGGER = LoggerFactory.getLogger(RightsFilters.class);

    /** The filter of each core, or the reason why it's unavailable. */
    private static final Map<Object, Object> FILTERS = Collections.synchronizedMap(new WeakHashMap<>());

    private RightsFilters()
    {
    }

    /**
     * @param core a core
     * @param verdictCacheSize the maximum size in bytes of the verdicts cached by the filter, or -1 for the default
     *     size; only used when the filter of the core is created
     * @return the filter of the core, or {@code null} if it's unavailable (see {@link #getUnavailableReason(Object)})
     */
    public static RightsFilter get(SolrCore core, long verdictCacheSize)
    {
        return get(core, core.getName(), verdictCacheSize, filter -> core.addCloseHook(new CloseHook()
        {
            @Override
            public void preClose(SolrCore closingCore)
            {
                FILTERS.remove(closingCore);
                filter.close();
            }
        }));
    }

    /**
     * @param core a core
     * @param coreName the name of the core
     * @param verdictCacheSize the maximum size in bytes of the verdicts cached by the filter, or -1 for the default
     * @param onCreate called with the filter of the core when it's created, to release it when the core closes
     * @return the filter of the core, or {@code null} if it's unavailable
     */
    static RightsFilter get(Object core, String coreName, long verdictCacheSize, Consumer<RightsFilter> onCreate)
    {
        Object filter;
        synchronized (FILTERS) {
            filter = FILTERS.get(core);
            if (filter == null) {
                filter = create(Runtime.version().feature(), verdictCacheSize);
                FILTERS.put(core, filter);
                if (filter instanceof RightsFilter) {
                    onCreate.accept((RightsFilter) filter);
                } else {
                    LOGGER.warn("{} in core [{}]: {}. XWiki checks the view right of the search results itself, "
                        + "which can make results, counts and facets inaccurate.", UNAVAILABLE, coreName, filter);
                }
            }
        }
        return filter instanceof RightsFilter ? (RightsFilter) filter : null;
    }

    /**
     * @param core a core
     * @return the reason why the filter of the core is unavailable, or {@code null} if it's available
     */
    public static String getUnavailableReason(Object core)
    {
        Object filter = FILTERS.get(core);
        return filter instanceof String ? (String) filter : null;
    }

    /**
     * @param javaVersion the Java version (feature release) of the JVM
     * @param verdictCacheSize the maximum size in bytes of the verdicts cached by the filter, or -1 for the default
     * @return the filter, or the reason why it's unavailable
     */
    static Object create(int javaVersion, long verdictCacheSize)
    {
        if (javaVersion < REQUIRED_JAVA_VERSION) {
            return String.format("Solr runs on Java %d, the filter needs Java %d or later", javaVersion,
                REQUIRED_JAVA_VERSION);
        }
        try {
            return Class.forName(IMPLEMENTATION, true, RightsFilters.class.getClassLoader())
                .getConstructor(long.class).newInstance(verdictCacheSize);
        } catch (ReflectiveOperationException | LinkageError e) {
            LOGGER.debug("Failed to load the rights filter", e);
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            return String.format("Failed to load the filter, check the libraries of the core: %s", cause);
        }
    }
}

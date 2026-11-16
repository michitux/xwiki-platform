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
import java.util.List;

import org.apache.solr.common.util.NamedList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link XWikiRightsQParserPlugin}. This module's tests don't have the implementation of the filter,
 * like a search core whose libraries are incomplete: the available filter is tested with its implementation.
 *
 * @version $Id$
 */
class XWikiRightsQParserPluginTest
{
    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    private static NamedList<Object> args(String size)
    {
        NamedList<Object> args = new NamedList<>();
        args.add(XWikiRightsQParserPlugin.VERDICT_CACHE_SIZE_ARGUMENT, size);
        return args;
    }

    @Test
    void getVerdictCacheSize()
    {
        assertEquals(64L * 1024 * 1024, XWikiRightsQParserPlugin.getVerdictCacheSize(args(" 64 ")));
        // The default size, also when the property in solrconfig.xml isn't set.
        assertEquals(-1, XWikiRightsQParserPlugin.getVerdictCacheSize(null));
        assertEquals(-1, XWikiRightsQParserPlugin.getVerdictCacheSize(new NamedList<>()));
        assertEquals(-1, XWikiRightsQParserPlugin.getVerdictCacheSize(args("")));

        assertThrows(IllegalArgumentException.class, () -> XWikiRightsQParserPlugin.getVerdictCacheSize(args("0")));
        assertThrows(IllegalArgumentException.class,
            () -> XWikiRightsQParserPlugin.getVerdictCacheSize(args("64MB")));
    }

    @Test
    void init()
    {
        XWikiRightsQParserPlugin parser = new XWikiRightsQParserPlugin();
        parser.init(args("64"));
        assertEquals(64L * 1024 * 1024, parser.getVerdictCacheSize());

        XWikiRightsQParserPlugin invalid = new XWikiRightsQParserPlugin();
        invalid.init(args("big"));
        assertEquals(-1, invalid.getVerdictCacheSize());
        assertEquals("Invalid value [big] for [verdictCacheMaxRamMB], expected a positive number of MB, using the "
            + "default size", this.logCapture.getMessage(0));
    }

    @Test
    void unavailableFilter()
    {
        XWikiRightsQParserPlugin parser = new XWikiRightsQParserPlugin();
        List<RightsFilter> created = new ArrayList<>();
        assertNull(parser.getUnavailableReason());

        // Loaded once per core.
        assertNull(parser.getFilter("search", created::add));
        assertNull(parser.getFilter("search", created::add));

        assertTrue(created.isEmpty());
        assertTrue(parser.getUnavailableReason().startsWith("Failed to load the filter"));
        assertEquals(1, this.logCapture.size());
        assertTrue(this.logCapture.getMessage(0).startsWith(RightsFilters.UNAVAILABLE + " in core [search]: "));
    }
}

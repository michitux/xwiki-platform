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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xwiki.test.LogLevel;
import org.xwiki.test.junit5.LogCaptureExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;

/**
 * Validates {@link RightsFilters}. This module's tests don't have the implementation of the filter, like a search
 * core whose libraries are incomplete: the available filter is tested with its implementation.
 *
 * @version $Id$
 */
class RightsFiltersTest
{
    @RegisterExtension
    private LogCaptureExtension logCapture = new LogCaptureExtension(LogLevel.WARN);

    @Test
    void olderJava()
    {
        assertEquals("Solr runs on Java 17, the filter needs Java 21 or later", RightsFilters.create(17, -1));
    }

    @Test
    void missingImplementation()
    {
        assertEquals("Failed to load the filter, check the libraries of the core: java.lang.ClassNotFoundException: "
            + RightsFilters.IMPLEMENTATION, RightsFilters.create(RightsFilters.REQUIRED_JAVA_VERSION, -1));
    }

    @Test
    void coreWithoutTheParser()
    {
        assertNull(RightsFilters.get(null, "search", parser -> mock()));
        assertEquals("The core [search] doesn't register the [xwikirights] query parser, which holds the XWiki rights "
            + "filter", this.logCapture.getMessage(0));
    }

    @Test
    void filterOfTheParser()
    {
        XWikiRightsQParserPlugin parser = new XWikiRightsQParserPlugin();
        RightsFilter filter = mock();

        assertSame(filter, RightsFilters.get(parser, "search", rightsParser -> rightsParser == parser ? filter : null));
    }
}

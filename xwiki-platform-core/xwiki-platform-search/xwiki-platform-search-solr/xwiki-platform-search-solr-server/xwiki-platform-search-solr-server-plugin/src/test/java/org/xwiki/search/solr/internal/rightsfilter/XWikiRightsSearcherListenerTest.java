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
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit tests for {@link XWikiRightsSearcherListener}.
 *
 * @version $Id$
 */
class XWikiRightsSearcherListenerTest
{
    private static NamedList<Object> args(String size)
    {
        NamedList<Object> args = new NamedList<>();
        args.add(XWikiRightsSearcherListener.VERDICT_CACHE_SIZE_ARGUMENT, size);
        return args;
    }

    @Test
    void getVerdictCacheSize()
    {
        assertEquals(64L * 1024 * 1024, XWikiRightsSearcherListener.getVerdictCacheSize(args(" 64 ")));
        // The default size, also when the property in solrconfig.xml isn't set.
        assertEquals(-1, XWikiRightsSearcherListener.getVerdictCacheSize(null));
        assertEquals(-1, XWikiRightsSearcherListener.getVerdictCacheSize(new NamedList<>()));
        assertEquals(-1, XWikiRightsSearcherListener.getVerdictCacheSize(args("")));

        assertThrows(IllegalArgumentException.class, () -> XWikiRightsSearcherListener.getVerdictCacheSize(args("0")));
        assertThrows(IllegalArgumentException.class,
            () -> XWikiRightsSearcherListener.getVerdictCacheSize(args("64MB")));
    }
}

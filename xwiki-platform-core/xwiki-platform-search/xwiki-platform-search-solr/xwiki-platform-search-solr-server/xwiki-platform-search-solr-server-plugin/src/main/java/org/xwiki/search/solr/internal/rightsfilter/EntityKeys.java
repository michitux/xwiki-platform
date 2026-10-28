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

/**
 * Parses the keys of the entities that declare rights. Keys are serialized references with XWiki's default
 * serializer, where a backslash escapes the next character: {@code wiki:} for a wiki, {@code wiki:A.B.} (trailing
 * separator) for a space and {@code wiki:A.B.Page} for a document, which is also the value of the {@code docref}
 * field of the rows of the document. So the key of an entity is a prefix of the keys of the entities it contains.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class EntityKeys
{
    private static final char ESCAPE = '\\';

    private static final char WIKI_SEPARATOR = ':';

    private static final char SPACE_SEPARATOR = '.';

    /**
     * The kind of entity a key identifies.
     */
    public enum Kind
    {
        /** A wiki. */
        WIKI,

        /** A space. */
        SPACE,

        /** A document. */
        DOCUMENT
    }

    private EntityKeys()
    {
    }

    /**
     * @param key the key of an entity, or a serialized user or group reference
     * @return the key of the wiki of the entity, or {@code null} if the key has no wiki part
     */
    public static String getWikiKey(String key)
    {
        int end = findWikiSeparator(key);
        return end < 0 ? null : key.substring(0, end + 1);
    }

    /**
     * @param key the key of an entity
     * @return the kind of entity it identifies
     */
    public static Kind getKind(String key)
    {
        int wikiSeparator = findWikiSeparator(key);
        if (wikiSeparator == key.length() - 1) {
            return Kind.WIKI;
        }

        return endsWithSeparator(key, wikiSeparator) ? Kind.SPACE : Kind.DOCUMENT;
    }

    /**
     * @param key the key of an entity
     * @return the keys of the spaces and the wiki containing the entity, the nearest first
     */
    public static List<String> getAncestorKeys(String key)
    {
        int wikiSeparator = findWikiSeparator(key);
        List<String> ancestors = new ArrayList<>();
        if (wikiSeparator < 0) {
            return ancestors;
        }

        // The end (exclusive) of each space key: each unescaped space separator, except a trailing one which ends the
        // key of the entity itself.
        int end = endsWithSeparator(key, wikiSeparator) ? key.length() - 1 : key.length();
        boolean escaped = false;
        for (int i = wikiSeparator + 1; i < end; i++) {
            char c = key.charAt(i);
            if (escaped) {
                escaped = false;
            } else if (c == ESCAPE) {
                escaped = true;
            } else if (c == SPACE_SEPARATOR) {
                ancestors.add(0, key.substring(0, i + 1));
            }
        }
        if (wikiSeparator < key.length() - 1) {
            ancestors.add(key.substring(0, wikiSeparator + 1));
        }

        return ancestors;
    }

    private static int findWikiSeparator(String key)
    {
        boolean escaped = false;
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (escaped) {
                escaped = false;
            } else if (c == ESCAPE) {
                escaped = true;
            } else if (c == WIKI_SEPARATOR) {
                return i;
            }
        }

        return -1;
    }

    /**
     * @return {@code true} if the key ends with an unescaped space separator after the wiki part
     */
    private static boolean endsWithSeparator(String key, int wikiSeparator)
    {
        int last = key.length() - 1;
        if (last <= wikiSeparator || key.charAt(last) != SPACE_SEPARATOR) {
            return false;
        }

        // The separator is escaped if preceded by an odd number of escapes.
        int escapes = 0;
        for (int i = last - 1; i > wikiSeparator && key.charAt(i) == ESCAPE; i--) {
            escapes++;
        }

        return escapes % 2 == 0;
    }
}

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

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;

/**
 * Converts between keys and the readable names of the tests: {@code wiki:} for a wiki, {@code wiki:A.B.} for a space
 * and {@code wiki:A.B.Page} for a document, where a backslash escapes the next character (as with XWiki's default
 * serializer).
 *
 * @version $Id$
 */
public final class TestKeys
{
    private static final char ESCAPE = '\\';

    private TestKeys()
    {
    }

    /**
     * @param name the readable name of an entity
     * @return the key of the entity
     */
    public static String key(String name)
    {
        List<String> names = parse(name);
        String wiki = names.get(0);
        if (names.size() == 1) {
            return EntityKeys.getKey(new WikiReference(wiki));
        }
        List<String> rest = names.subList(1, names.size());
        if (rest.get(rest.size() - 1).isEmpty()) {
            return EntityKeys.getKey(new SpaceReference(wiki, rest.subList(0, rest.size() - 1)));
        }
        return EntityKeys.getKey(
            new DocumentReference(wiki, rest.subList(0, rest.size() - 1), rest.get(rest.size() - 1)));
    }

    /**
     * @param name the readable name of a document
     * @return the reference of the document
     */
    public static DocumentReference document(String name)
    {
        return EntityKeys.getDocumentReference(key(name));
    }

    /**
     * @param key the key of an entity
     * @return the readable name of the entity
     */
    public static String name(String key)
    {
        if (key == null) {
            return null;
        }
        String[] segments = key.split("/", -1);
        StringBuilder builder = new StringBuilder(escape(decode(segments[0]))).append(':');
        for (int i = 1; i < segments.length; i++) {
            if (i > 1) {
                builder.append('.');
            }
            builder.append(escape(decode(segments[i])));
        }
        return builder.toString();
    }

    /**
     * @param name a readable name
     * @return the wiki name, then the names of the spaces and document (an empty last name for a space)
     */
    private static List<String> parse(String name)
    {
        List<String> names = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean escaped = false;
        for (char c : name.toCharArray()) {
            if (escaped) {
                current.append(c);
                escaped = false;
            } else if (c == ESCAPE) {
                escaped = true;
            } else if (c == ':' && names.isEmpty() || c == '.' && !names.isEmpty()) {
                names.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty() || names.size() > 1 || !name.endsWith(":")) {
            names.add(current.toString());
        }
        return names;
    }

    private static String decode(String segment)
    {
        return URLDecoder.decode(segment, StandardCharsets.UTF_8);
    }

    private static String escape(String name)
    {
        return name.replace("\\", "\\\\").replace(".", "\\.").replace(":", "\\:");
    }
}

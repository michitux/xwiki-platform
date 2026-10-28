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
package org.xwiki.security.settlement.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Escaping and splitting helpers for the string encodings of rules and right tables. Every separator is escaped with a
 * backslash in values, so splitting on unescaped separators, outer separator first, recovers the values.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
final class Codec
{
    static final char ESCAPE = '\\';

    static final char FIELD_SEPARATOR = '|';

    static final char ITEM_SEPARATOR = ',';

    static final char RECORD_SEPARATOR = ';';

    private Codec()
    {
    }

    static void appendEscaped(StringBuilder builder, String value)
    {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == ESCAPE || c == FIELD_SEPARATOR || c == ITEM_SEPARATOR || c == RECORD_SEPARATOR) {
                builder.append(ESCAPE);
            }
            builder.append(c);
        }
    }

    /**
     * Append a list as its size followed by each escaped item preceded by the item separator, so that an empty list and
     * a list holding an empty string are distinct.
     */
    static void appendList(StringBuilder builder, Collection<String> items)
    {
        builder.append(items.size());
        for (String item : items) {
            builder.append(ITEM_SEPARATOR);
            appendEscaped(builder, item);
        }
    }

    static String unescape(String value)
    {
        if (value.indexOf(ESCAPE) < 0) {
            return value;
        }

        StringBuilder builder = new StringBuilder(value.length());
        boolean escaped = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == ESCAPE && !escaped) {
                escaped = true;
            } else {
                builder.append(c);
                escaped = false;
            }
        }

        return builder.toString();
    }

    /**
     * Split on the unescaped occurrences of the separator, keeping the escapes in the parts.
     */
    static List<String> split(String value, char separator)
    {
        List<String> parts = new ArrayList<>();
        int start = 0;
        boolean escaped = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (escaped) {
                escaped = false;
            } else if (c == ESCAPE) {
                escaped = true;
            } else if (c == separator) {
                parts.add(value.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(value.substring(start));

        return parts;
    }

    static List<String> parseList(String value)
    {
        List<String> parts = split(value, ITEM_SEPARATOR);
        int size = Integer.parseInt(parts.get(0));
        if (size != parts.size() - 1) {
            throw new IllegalArgumentException("Invalid list size in [" + value + "]");
        }
        List<String> items = new ArrayList<>(size);
        for (int i = 1; i < parts.size(); i++) {
            items.add(unescape(parts.get(i)));
        }

        return items;
    }
}

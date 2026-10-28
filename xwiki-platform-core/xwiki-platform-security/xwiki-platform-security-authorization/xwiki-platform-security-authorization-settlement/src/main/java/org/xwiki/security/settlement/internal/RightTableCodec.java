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
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Encodes a {@link RightTable} as a string and back, so that XWiki can send the rights it knows, including the ones
 * registered at runtime by extensions, with each Solr query.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightTableCodec
{
    private static final String TRUE = "1";

    private static final String FALSE = "0";

    private static final int FIELD_COUNT = 6;

    private RightTableCodec()
    {
    }

    /**
     * @param table the table to encode
     * @return the encoded table
     */
    public static String encode(RightTable table)
    {
        StringBuilder builder = new StringBuilder();
        for (int right = 0; right < table.size(); right++) {
            if (right > 0) {
                builder.append(Codec.RECORD_SEPARATOR);
            }
            Codec.appendEscaped(builder, table.getName(right));
            builder.append(Codec.FIELD_SEPARATOR);
            builder.append(table.getDefaultState(right).name());
            builder.append(Codec.FIELD_SEPARATOR);
            builder.append(table.getTieResolutionPolicy(right).name());
            builder.append(Codec.FIELD_SEPARATOR);
            builder.append(table.getInheritanceOverridePolicy(right) ? TRUE : FALSE);
            builder.append(Codec.FIELD_SEPARATOR);
            List<String> implied = new ArrayList<>();
            long impliedRights = table.getImpliedRights(right);
            for (long remaining = impliedRights; remaining != 0; remaining &= remaining - 1) {
                implied.add(table.getName(Long.numberOfTrailingZeros(remaining)));
            }
            Codec.appendList(builder, implied);
            builder.append(Codec.FIELD_SEPARATOR);
            List<String> levels = new ArrayList<>();
            for (LevelType level : LevelType.values()) {
                if ((table.getEnabledRights(level) & (1L << right)) != 0) {
                    levels.add(level.name());
                }
            }
            Codec.appendList(builder, levels);
        }

        return builder.toString();
    }

    /**
     * @param encoded an encoded table
     * @return the decoded table
     * @throws IllegalArgumentException if the table can't be decoded
     */
    public static RightTable decode(String encoded)
    {
        RightTable.Builder builder = new RightTable.Builder();
        List<List<String>> impliedNames = new ArrayList<>();
        if (!encoded.isEmpty()) {
            for (String record : Codec.split(encoded, Codec.RECORD_SEPARATOR)) {
                List<String> fields = Codec.split(record, Codec.FIELD_SEPARATOR);
                if (fields.size() != FIELD_COUNT) {
                    throw new IllegalArgumentException("Invalid right description [" + record + "]");
                }
                Set<LevelType> levels = EnumSet.noneOf(LevelType.class);
                for (String level : Codec.parseList(fields.get(5))) {
                    levels.add(LevelType.valueOf(level));
                }
                builder.add(Codec.unescape(fields.get(0)), AccessState.valueOf(fields.get(1)),
                    AccessState.valueOf(fields.get(2)), TRUE.equals(fields.get(3)), levels);
                impliedNames.add(Codec.parseList(fields.get(4)));
            }
        }

        for (int right = 0; right < impliedNames.size(); right++) {
            long implied = 0;
            for (String name : impliedNames.get(right)) {
                int index = builder.indexOf(name);
                if (index < 0) {
                    throw new IllegalArgumentException("Unknown implied right [" + name + "]");
                }
                implied |= 1L << index;
            }
            builder.setImpliedRights(right, implied);
        }

        return builder.build();
    }
}

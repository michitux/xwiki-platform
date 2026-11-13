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
package org.xwiki.search.solr.internal.rightsfilter.contract;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.xwiki.model.EntityType;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.RuleState;

/**
 * Encodes the rights sent with a clause, in the order in which the settlement evaluates them. Each right is
 * {@code name:default:tie:override:targets:implied}, rights being separated by {@code ;}: the name is URL encoded,
 * the states are {@code A} (allow) or {@code D} (deny), the override policy is {@code 1} or {@code 0}, the targets are
 * the letters {@code W} (wiki), {@code S} (space) and {@code D} (document), or {@code *} for the main wiki only,
 * and the implied rights are the comma separated indexes of the implied rights in the list. Implications of rights
 * that aren't in the list are dropped. The encoded value only contains characters that don't need quoting in Solr
 * local parameters.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsTableCodec
{
    private static final char RIGHT_SEPARATOR = ';';

    private static final char FIELD_SEPARATOR = ':';

    private static final char INDEX_SEPARATOR = ',';

    private static final String MAIN_WIKI_ONLY = "*";

    private static final int FIELD_COUNT = 6;

    private RightsTableCodec()
    {
    }

    /**
     * @param rights the rights, in the order in which they are evaluated, with distinct names
     * @return the encoded rights
     */
    public static String encode(List<? extends RightDescription> rights)
    {
        Map<String, Integer> indexes = new HashMap<>();
        for (int i = 0; i < rights.size(); i++) {
            indexes.put(rights.get(i).getName(), i);
        }
        StringBuilder builder = new StringBuilder();
        for (RightDescription right : rights) {
            if (builder.length() > 0) {
                builder.append(RIGHT_SEPARATOR);
            }
            builder.append(URLEncoder.encode(right.getName(), StandardCharsets.UTF_8)).append(FIELD_SEPARATOR);
            builder.append(encode(right.getDefaultState())).append(FIELD_SEPARATOR);
            builder.append(encode(right.getTieResolutionPolicy())).append(FIELD_SEPARATOR);
            builder.append(right.getInheritanceOverridePolicy() ? '1' : '0').append(FIELD_SEPARATOR);
            builder.append(encode(right.getTargetedEntityType())).append(FIELD_SEPARATOR);
            boolean first = true;
            for (RightDescription implied : right.getImpliedRightDescriptions()) {
                Integer index = indexes.get(implied.getName());
                if (index != null) {
                    if (!first) {
                        builder.append(INDEX_SEPARATOR);
                    }
                    builder.append(index);
                    first = false;
                }
            }
        }
        return builder.toString();
    }

    /**
     * @param encoded encoded rights
     * @return the rights
     * @throws IllegalArgumentException if the rights are invalid
     */
    public static List<RightDescription> decode(String encoded)
    {
        if (encoded == null || encoded.isEmpty()) {
            throw new IllegalArgumentException("No rights");
        }
        List<String[]> fields = new ArrayList<>();
        List<ClauseRight> rights = new ArrayList<>();
        for (String encodedRight : encoded.split(String.valueOf(RIGHT_SEPARATOR), -1)) {
            String[] rightFields = encodedRight.split(String.valueOf(FIELD_SEPARATOR), -1);
            if (rightFields.length != FIELD_COUNT || rightFields[0].isEmpty()) {
                throw new IllegalArgumentException("Invalid right [" + encodedRight + "]");
            }
            fields.add(rightFields);
            rights.add(new ClauseRight(URLDecoder.decode(rightFields[0], StandardCharsets.UTF_8),
                decodeState(rightFields[1]), decodeState(rightFields[2]), decodeBoolean(rightFields[3]),
                decodeTargets(rightFields[4])));
        }
        for (int i = 0; i < rights.size(); i++) {
            String implied = fields.get(i)[FIELD_COUNT - 1];
            if (!implied.isEmpty()) {
                for (String index : implied.split(String.valueOf(INDEX_SEPARATOR), -1)) {
                    rights.get(i).addImpliedRight(rights.get(decodeIndex(index, rights.size())));
                }
            }
        }
        return List.copyOf(rights);
    }

    private static char encode(RuleState state)
    {
        return state == RuleState.ALLOW ? 'A' : 'D';
    }

    private static String encode(Set<EntityType> targets)
    {
        if (targets == null) {
            return MAIN_WIKI_ONLY;
        }
        StringBuilder builder = new StringBuilder();
        if (targets.contains(EntityType.WIKI)) {
            builder.append('W');
        }
        if (targets.contains(EntityType.SPACE)) {
            builder.append('S');
        }
        if (targets.contains(EntityType.DOCUMENT)) {
            builder.append('D');
        }
        return builder.toString();
    }

    private static RuleState decodeState(String state)
    {
        switch (state) {
            case "A":
                return RuleState.ALLOW;
            case "D":
                return RuleState.DENY;
            default:
                throw new IllegalArgumentException("Invalid state [" + state + "]");
        }
    }

    private static boolean decodeBoolean(String value)
    {
        switch (value) {
            case "1":
                return true;
            case "0":
                return false;
            default:
                throw new IllegalArgumentException("Invalid policy [" + value + "]");
        }
    }

    private static Set<EntityType> decodeTargets(String targets)
    {
        if (MAIN_WIKI_ONLY.equals(targets)) {
            return null;
        }
        Set<EntityType> types = EnumSet.noneOf(EntityType.class);
        for (char target : targets.toCharArray()) {
            switch (target) {
                case 'W':
                    types.add(EntityType.WIKI);
                    break;
                case 'S':
                    types.add(EntityType.SPACE);
                    break;
                case 'D':
                    types.add(EntityType.DOCUMENT);
                    break;
                default:
                    throw new IllegalArgumentException("Invalid targets [" + targets + "]");
            }
        }
        return types;
    }

    private static int decodeIndex(String index, int size)
    {
        try {
            int value = Integer.parseInt(index);
            if (value >= 0 && value < size) {
                return value;
            }
        } catch (NumberFormatException e) {
            // Reported below.
        }
        throw new IllegalArgumentException("Invalid index of an implied right [" + index + "]");
    }
}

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
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SimplePortableSecurityRule;

/**
 * A rule as indexed in {@link RightsFilterContract#FIELD_ACL_RULES}: {@code key|sequence|type|version|data}, where
 * the key is the key of the entity declaring the rule (see {@link EntityKeys}), the sequence is the position of the
 * rule among the rules of the entity, and the type and version tell how to read the data.
 * <p>
 * The only type is {@value #TYPE_ACL}, for {@link SimplePortableSecurityRule}s: its data is
 * {@code state|rights|users|groups}, the state being {@code A} or {@code D}, the rights a comma separated list of
 * URL encoded names, and the users and groups comma separated lists of keys, {@value #GUEST} standing for the guest
 * user. A rule that can't be described as data is indexed with the type {@value #TYPE_OPAQUE}: the search core hides
 * what such a rule governs, as for any type or version it doesn't know.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RuleToken
{
    /** The type of the rules described by a {@link SimplePortableSecurityRule}. */
    public static final String TYPE_ACL = "acl";

    /** The type of the rules that can't be described as data. */
    public static final String TYPE_OPAQUE = "opaque";

    /** The key standing for the guest user. */
    public static final String GUEST = "-";

    private static final int ACL_VERSION = 1;

    private static final String ALLOW = "A";

    private static final String DENY = "D";

    private static final String INVALID_RULE = "Invalid rule [";

    private static final String SEPARATOR = "|";

    private static final String SEPARATOR_PATTERN = "\\|";

    private static final String LIST_SEPARATOR = ",";

    private static final int FIELDS = 5;

    private static final int ACL_FIELDS = 4;

    private final String entityKey;

    private final int sequence;

    private final String type;

    private final int version;

    private final String data;

    private RuleToken(String entityKey, int sequence, String type, int version, String data)
    {
        this.entityKey = entityKey;
        this.sequence = sequence;
        this.type = type;
        this.version = version;
        this.data = data;
    }

    /**
     * @param entityKey the key of the entity declaring the rule
     * @param sequence the position of the rule among the rules of the entity
     * @param rule the rule
     * @return the token of the rule
     */
    public static RuleToken acl(String entityKey, int sequence, SimplePortableSecurityRule rule)
    {
        if (rule.getState() == RuleState.UNDETERMINED) {
            return opaque(entityKey, sequence);
        }
        String state = rule.getState() == RuleState.ALLOW ? ALLOW : DENY;
        List<String> rights = rule.getRights().stream().sorted()
            .map(right -> URLEncoder.encode(right, StandardCharsets.UTF_8)).toList();
        List<String> users = rule.getUsers().stream().map(user -> user != null ? EntityKeys.getKey(user) : GUEST)
            .sorted().toList();
        List<String> groups = rule.getGroups().stream().map(EntityKeys::getKey).sorted().toList();
        return new RuleToken(entityKey, sequence, TYPE_ACL, ACL_VERSION, String.join(SEPARATOR, state,
            String.join(LIST_SEPARATOR, rights), String.join(LIST_SEPARATOR, users),
            String.join(LIST_SEPARATOR, groups)));
    }

    /**
     * @param entityKey the key of the entity declaring the rule
     * @param sequence the position of the rule among the rules of the entity
     * @return the token of a rule that can't be described as data
     */
    public static RuleToken opaque(String entityKey, int sequence)
    {
        return new RuleToken(entityKey, sequence, TYPE_OPAQUE, 1, "");
    }

    /**
     * @param encoded an encoded token
     * @return the token
     * @throws IllegalArgumentException if the key, sequence or version is invalid (an unknown type isn't an error)
     */
    public static RuleToken decode(String encoded)
    {
        String[] fields = encoded.split(SEPARATOR_PATTERN, FIELDS);
        if (fields.length != FIELDS) {
            throw new IllegalArgumentException(INVALID_RULE + encoded + "]");
        }
        // Validates the key.
        EntityKeys.getWikiKey(fields[0]);
        try {
            return new RuleToken(fields[0], Integer.parseInt(fields[1]), fields[2], Integer.parseInt(fields[3]),
                fields[4]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(INVALID_RULE + encoded + "]", e);
        }
    }

    /**
     * @return the encoded token
     */
    public String encode()
    {
        return String.join(SEPARATOR, this.entityKey, String.valueOf(this.sequence), this.type,
            String.valueOf(this.version), this.data);
    }

    /**
     * @return the key of the entity declaring the rule
     */
    public String getEntityKey()
    {
        return this.entityKey;
    }

    /**
     * @return the position of the rule among the rules of the entity
     */
    public int getSequence()
    {
        return this.sequence;
    }

    /**
     * @return the type of the rule
     */
    public String getType()
    {
        return this.type;
    }

    /**
     * @param subjects gives the reference of a user or group from its key (e.g., shared instances)
     * @return the rule, or {@code null} if it's opaque, of an unknown type or version, or its data is invalid
     */
    public SecurityRule toRule(Function<String, DocumentReference> subjects)
    {
        if (!TYPE_ACL.equals(this.type) || this.version != ACL_VERSION) {
            return null;
        }
        String[] fields = this.data.split(SEPARATOR_PATTERN, -1);
        RuleState state = fields.length == ACL_FIELDS && !fields[1].isEmpty() ? decodeState(fields[0]) : null;
        if (state == null) {
            return null;
        }
        try {
            List<String> rights = split(fields[1]).stream()
                .map(right -> URLDecoder.decode(right, StandardCharsets.UTF_8)).toList();
            List<DocumentReference> users = new ArrayList<>();
            for (String user : split(fields[2])) {
                users.add(GUEST.equals(user) ? null : Objects.requireNonNull(subjects.apply(user)));
            }
            List<DocumentReference> groups = new ArrayList<>();
            for (String group : split(fields[3])) {
                groups.add(Objects.requireNonNull(subjects.apply(group)));
            }
            return new SimplePortableSecurityRule(state, rights, users, groups);
        } catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }

    private static RuleState decodeState(String state)
    {
        if (ALLOW.equals(state)) {
            return RuleState.ALLOW;
        } else if (DENY.equals(state)) {
            return RuleState.DENY;
        }
        return null;
    }

    private static List<String> split(String list)
    {
        return list.isEmpty() ? List.of() : List.of(list.split(LIST_SEPARATOR, -1));
    }

    @Override
    public String toString()
    {
        return encode();
    }
}

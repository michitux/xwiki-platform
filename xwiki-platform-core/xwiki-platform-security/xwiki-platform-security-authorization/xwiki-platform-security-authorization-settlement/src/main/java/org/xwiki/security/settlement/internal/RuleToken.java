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
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * One security rule of an entity as a self-contained string, so that it can be indexed (in Solr) and evaluated
 * without access to XWiki. The encoding starts with the key of the entity the rule belongs to and a sequence number,
 * so that sorting the tokens (as Solr does for multi-valued doc values) groups them by entity and keeps the order of
 * the rules of each entity, which the settlement can depend on.
 * <p>
 * Users and groups are serialized references; the guest user is the empty string in the encoding and {@code null} in
 * {@link #getUsers()}. A rule that can't be described as data is <em>opaque</em>: whoever evaluates it must fail
 * closed, as its effect is unknown.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RuleToken
{
    /** The version of the encoding. A token with another version is decoded as opaque. */
    public static final String FORMAT_VERSION = "1";

    private static final String ALLOW = "A";

    private static final String DENY = "D";

    private static final String OPAQUE = "X";

    private static final String GUEST = "";

    private static final int FIELD_COUNT = 7;

    private static final String INVALID_TOKEN = "Invalid rule token [%s]";

    private final String entityKey;

    private final int sequence;

    private final AccessState state;

    private final List<String> rights;

    private final List<String> users;

    private final List<String> groups;

    /**
     * @param entityKey the key of the entity the rule belongs to
     * @param sequence the position of the rule among the rules of the entity
     * @param state the state of the rule, {@code null} for an opaque rule
     * @param rights the names of the rights the rule matches
     * @param users the users the rule matches, {@code null} for the guest user
     * @param groups the groups the rule matches
     */
    public RuleToken(String entityKey, int sequence, AccessState state, List<String> rights, List<String> users,
        List<String> groups)
    {
        this.entityKey = entityKey;
        this.sequence = sequence;
        this.state = state;
        this.rights = rights;
        this.users = users;
        this.groups = groups;
    }

    /**
     * @param entityKey the key of the entity the rule belongs to
     * @param sequence the position of the rule among the rules of the entity
     * @return an opaque rule, whose effect is unknown
     */
    public static RuleToken opaque(String entityKey, int sequence)
    {
        return new RuleToken(entityKey, sequence, null, Collections.emptyList(), Collections.emptyList(),
            Collections.emptyList());
    }

    /**
     * @return the key of the entity the rule belongs to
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
     * @return the state of the rule, {@code null} for an opaque rule
     */
    public AccessState getState()
    {
        return this.state;
    }

    /**
     * @return {@code true} if the rule can't be evaluated, which must fail closed
     */
    public boolean isOpaque()
    {
        return this.state == null;
    }

    /**
     * @return the names of the rights the rule matches
     */
    public List<String> getRights()
    {
        return this.rights;
    }

    /**
     * @return the users the rule matches, {@code null} standing for the guest user
     */
    public List<String> getUsers()
    {
        return this.users;
    }

    /**
     * @return the groups the rule matches
     */
    public List<String> getGroups()
    {
        return this.groups;
    }

    /**
     * @return the encoded token
     */
    public String encode()
    {
        StringBuilder builder = new StringBuilder();
        Codec.appendEscaped(builder, this.entityKey);
        builder.append(Codec.FIELD_SEPARATOR);
        builder.append(String.format(Locale.ROOT, "%05d", this.sequence));
        builder.append(Codec.FIELD_SEPARATOR);
        builder.append(FORMAT_VERSION);
        builder.append(Codec.FIELD_SEPARATOR);
        builder.append(encodeState());
        builder.append(Codec.FIELD_SEPARATOR);
        Codec.appendList(builder, this.rights);
        builder.append(Codec.FIELD_SEPARATOR);
        List<String> encodedUsers = new ArrayList<>(this.users.size());
        for (String user : this.users) {
            encodedUsers.add(user == null ? GUEST : user);
        }
        Codec.appendList(builder, encodedUsers);
        builder.append(Codec.FIELD_SEPARATOR);
        Codec.appendList(builder, this.groups);

        return builder.toString();
    }

    private String encodeState()
    {
        if (this.state == null) {
            return OPAQUE;
        }

        return this.state == AccessState.ALLOW ? ALLOW : DENY;
    }

    /**
     * Decode a token. A token that has a valid entity key and sequence but can't be decoded otherwise (e.g., because
     * it was encoded with another format version) is decoded as an opaque rule.
     *
     * @param token the encoded token
     * @return the decoded rule
     * @throws IllegalArgumentException if not even the entity key can be decoded
     */
    public static RuleToken decode(String token)
    {
        List<String> fields = Codec.split(token, Codec.FIELD_SEPARATOR);
        if (fields.size() < 2) {
            throw new IllegalArgumentException(String.format(INVALID_TOKEN, token));
        }
        String entityKey = Codec.unescape(fields.get(0));
        int sequence;
        try {
            sequence = Integer.parseInt(fields.get(1));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(String.format(INVALID_TOKEN, token), e);
        }

        if (fields.size() != FIELD_COUNT || !FORMAT_VERSION.equals(fields.get(2))) {
            return opaque(entityKey, sequence);
        }

        try {
            AccessState state = decodeState(fields.get(3));
            if (state == null) {
                return opaque(entityKey, sequence);
            }
            List<String> users = Codec.parseList(fields.get(5));
            for (int i = 0; i < users.size(); i++) {
                if (GUEST.equals(users.get(i))) {
                    users.set(i, null);
                }
            }

            return new RuleToken(entityKey, sequence, state, Codec.parseList(fields.get(4)), users,
                Codec.parseList(fields.get(6)));
        } catch (IllegalArgumentException e) {
            return opaque(entityKey, sequence);
        }
    }

    private static AccessState decodeState(String state)
    {
        if (ALLOW.equals(state)) {
            return AccessState.ALLOW;
        } else if (DENY.equals(state)) {
            return AccessState.DENY;
        }

        return null;
    }

    @Override
    public String toString()
    {
        return encode();
    }
}

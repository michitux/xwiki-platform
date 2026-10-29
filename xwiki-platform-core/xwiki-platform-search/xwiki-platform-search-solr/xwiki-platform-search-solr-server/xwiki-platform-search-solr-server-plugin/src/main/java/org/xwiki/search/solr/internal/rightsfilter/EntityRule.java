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

import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import org.xwiki.security.settlement.internal.AccessState;
import org.xwiki.security.settlement.internal.RuleToken;

/**
 * A security rule of an entity, decoded from its indexed {@link RuleToken}.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class EntityRule
{
    private final AccessState state;

    private final Set<String> rights;

    private final boolean guest;

    private final Set<String> users;

    private final Set<String> groups;

    /**
     * @param token the decoded token, which must not be opaque
     * @param interner returns the shared instance of a string, as the same rights and groups appear in many rules
     */
    public EntityRule(RuleToken token, UnaryOperator<String> interner)
    {
        this.state = token.getState();
        this.rights = intern(token.getRights(), interner);
        this.guest = token.getUsers().contains(null);
        this.users = intern(token.getUsers(), interner);
        this.groups = intern(token.getGroups(), interner);
    }

    private static Set<String> intern(Collection<String> values, UnaryOperator<String> interner)
    {
        // The immutable sets are compact, which matters as most rules have one or two values.
        return values.stream().filter(Objects::nonNull).map(interner)
            .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * @return the state of the rule
     */
    public AccessState getState()
    {
        return this.state;
    }

    /**
     * @param right the name of a right
     * @return {@code true} if the rule matches the right
     */
    public boolean matchRight(String right)
    {
        return this.rights.contains(right);
    }

    /**
     * @param user the serialized reference of a user, {@code null} for the guest user
     * @return {@code true} if the rule matches the user
     */
    public boolean matchUser(String user)
    {
        return user == null ? this.guest : this.users.contains(user);
    }

    /**
     * @return the serialized references of the groups matched by the rule
     */
    public Set<String> getGroups()
    {
        return this.groups;
    }

    /**
     * @param group the serialized reference of a group
     * @return {@code true} if the rule matches the group
     */
    public boolean matchGroup(String group)
    {
        return this.groups.contains(group);
    }
}

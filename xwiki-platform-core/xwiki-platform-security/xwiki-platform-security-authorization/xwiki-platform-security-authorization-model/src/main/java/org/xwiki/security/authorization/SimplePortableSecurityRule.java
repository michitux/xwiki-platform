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
package org.xwiki.security.authorization;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.stability.Unstable;

/**
 * A security rule that is fully described by data: a state, the names of the rights it matches, and the users and
 * groups it applies to. Such a rule can be evaluated outside of XWiki, e.g., by the Solr search core to filter search
 * results according to the view right, which rebuilds the same rule from its indexed description. Rules of other
 * classes can only be evaluated by XWiki, and the Solr search core hides what they govern.
 * <p>
 * Rights are matched by name, so that the rule also matches rights that aren't registered as a {@link Right}. A group
 * of the rule also matches as a user, which is how XWiki settles the access of the group itself.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
@Unstable
public class SimplePortableSecurityRule implements GroupListingSecurityRule
{
    private final RuleState state;

    private final Set<String> rights;

    private final Set<DocumentReference> users;

    private final Set<DocumentReference> groups;

    /**
     * @param state the state the rule applies, {@link RuleState#ALLOW} or {@link RuleState#DENY}
     * @param rights the names of the rights matched by the rule
     * @param users the references of the users matched by the rule, a {@code null} element standing for the guest
     *     user; {@code null} for none
     * @param groups the references of the groups matched by the rule; {@code null} for none
     */
    public SimplePortableSecurityRule(RuleState state, Collection<String> rights,
        Collection<DocumentReference> users, Collection<DocumentReference> groups)
    {
        this.state = Objects.requireNonNull(state);
        this.rights = Set.copyOf(rights);
        // Not Set.copyOf(), which rejects the null element standing for the guest user.
        this.users = users != null && !users.isEmpty()
            ? Collections.unmodifiableSet(new HashSet<>(users)) : Collections.emptySet();
        this.groups = groups != null && !groups.isEmpty() ? Set.copyOf(groups) : Collections.emptySet();
    }

    @Override
    public boolean match(Right right)
    {
        return this.rights.contains(right.getName());
    }

    @Override
    public boolean match(RightDescription right)
    {
        return this.rights.contains(right.getName());
    }

    @Override
    public boolean match(GroupSecurityReference group)
    {
        return this.groups.contains(group.getOriginalReference());
    }

    @Override
    public boolean match(UserSecurityReference user)
    {
        DocumentReference reference = user.getOriginalReference();
        return this.users.contains(reference) || reference != null && this.groups.contains(reference);
    }

    @Override
    public RuleState getState()
    {
        return this.state;
    }

    /**
     * @return the names of the rights matched by this rule
     */
    public Set<String> getRights()
    {
        return this.rights;
    }

    /**
     * @return the references of the users matched by this rule, a {@code null} element standing for the guest user
     */
    public Set<DocumentReference> getUsers()
    {
        return this.users;
    }

    @Override
    public Set<DocumentReference> getGroups()
    {
        return this.groups;
    }

    @Override
    public boolean equals(Object object)
    {
        if (object == this) {
            return true;
        }
        if (object == null || object.getClass() != getClass()) {
            return false;
        }
        SimplePortableSecurityRule other = (SimplePortableSecurityRule) object;
        return this.state == other.state && this.rights.equals(other.rights) && this.users.equals(other.users)
            && this.groups.equals(other.groups);
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(this.state, this.rights, this.users, this.groups);
    }

    @Override
    public String toString()
    {
        return getClass().getSimpleName() + "[state=" + this.state + ", rights=" + this.rights + ", users="
            + this.users + ", groups=" + this.groups + ']';
    }
}

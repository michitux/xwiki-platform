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
package org.xwiki.security.authorization.internal;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import org.apache.commons.lang3.builder.ToStringBuilder;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.DocumentReferenceResolver;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightSet;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SimplePortableSecurityRule;
import org.xwiki.security.internal.XWikiConstants;
import org.xwiki.text.XWikiToStringStyle;

import com.xpn.xwiki.objects.BaseObject;
import com.xpn.xwiki.objects.classes.GroupsClass;
import com.xpn.xwiki.objects.classes.LevelsClass;
import com.xpn.xwiki.objects.classes.UsersClass;

/**
 * Wrapper around xwiki rights objects to convert them into security rules.
 *
 * @version $Id$
 * @since 4.0M2
 */
public final class XWikiSecurityRule extends SimplePortableSecurityRule
{
    /**
     * Constructor to used for implied rules.
     *
     * @param rights The set of rights.
     * @param state The state of this rights object.
     * @param users The set of users.
     * @param groups The set of groups.
     */
    protected XWikiSecurityRule(Set<Right> rights, RuleState state, Collection<DocumentReference> users,
        Collection<DocumentReference> groups)
    {
        super(state, rights.stream().map(Right::getName).toList(), users, groups);
    }

    /**
     * Create and return a new Security rule based on an existing BaseObject.
     *
     * @param obj An xwiki rights object.
     * @param resolver A document reference resolver for user and group pages.
     * @param wikiReference A reference to the wiki from which these rules are extracted.
     * @param disableEditRight when true, edit right is disregarded while building this rule.
     * @return a new {@link XWikiSecurityRule}
     * @throws IllegalArgumentException if the source object for the rules is badly formed.
     */
    static SecurityRule createNewRule(BaseObject obj, DocumentReferenceResolver<String> resolver,
        WikiReference wikiReference, boolean disableEditRight) throws IllegalArgumentException
    {
        RuleState state =
            (obj.getIntValue(XWikiConstants.ALLOW_FIELD_NAME) == 1) ? RuleState.ALLOW : RuleState.DENY;
        Set<Right> rights = getRights(obj, disableEditRight);
        if (rights.isEmpty()) {
            throw new IllegalArgumentException("No rights to build this rule.");
        }

        Set<DocumentReference> users = getUsers(obj, resolver, wikiReference);
        Set<DocumentReference> groups = new HashSet<>();
        for (String group : GroupsClass.getListFromString(obj.getStringValue(XWikiConstants.GROUPS_FIELD_NAME))) {
            groups.add(resolver.resolve(group, wikiReference));
        }
        if (users.isEmpty() && groups.isEmpty()) {
            throw new IllegalArgumentException("No user/group to build this rule.");
        }

        return new XWikiSecurityRule(rights, state, users, groups);
    }

    private static Set<Right> getRights(BaseObject obj, boolean disableEditRight)
    {
        Set<Right> rights = new RightSet();
        for (String level : LevelsClass.getListFromString(obj.getStringValue(XWikiConstants.LEVELS_FIELD_NAME))) {
            Right right = Right.toRight(level);
            if (right != Right.ILLEGAL && (!disableEditRight || right != Right.EDIT)) {
                rights.add(right);
            }
        }
        return rights;
    }

    private static Set<DocumentReference> getUsers(BaseObject obj, DocumentReferenceResolver<String> resolver,
        WikiReference wikiReference)
    {
        Set<DocumentReference> users = new HashSet<>();
        for (String user : UsersClass.getListFromString(obj.getStringValue(XWikiConstants.USERS_FIELD_NAME))) {
            DocumentReference ref = resolver.resolve(user, wikiReference);
            if (XWikiConstants.GUEST_USER.equals(ref.getName())) {
                // In the database, Rights for public users (not logged in) are stored using a user named
                // XWikiGuest, while in SecurityUserReference the original reference for those users is null. So,
                // store rules for XWikiGuest to be matched by null.
                ref = null;
            }
            users.add(ref);
        }
        return users;
    }

    @Override
    public String toString()
    {
        ToStringBuilder builder = new ToStringBuilder(this, new XWikiToStringStyle());
        return builder
            .append("State", getState())
            .append("Rights", getRights())
            .append("Users", getUsers())
            .append("Groups", getGroups())
            .toString();
    }
}

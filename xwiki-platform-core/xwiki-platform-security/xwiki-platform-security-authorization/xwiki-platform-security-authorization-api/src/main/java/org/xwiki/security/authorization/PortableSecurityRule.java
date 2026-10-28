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
import java.util.Set;

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.stability.Unstable;

/**
 * A {@link SecurityRule} that can describe itself as data: the rights it matches and the users and groups it applies
 * to. Such a rule can be evaluated outside of XWiki, e.g., by the Solr search core to filter search results according
 * to the view right, while a rule that doesn't implement this interface can only be evaluated by XWiki.
 * <p>
 * The description must be exact: {@link #match(Right)} must return {@code true} exactly for the rights of
 * {@link #getRights()}, {@link #match(UserSecurityReference)} exactly for the users whose original reference is in
 * {@link #getUsers()} and {@link #match(GroupSecurityReference)} exactly for the groups whose original reference is in
 * {@link #getGroups()}.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
@Unstable
public interface PortableSecurityRule extends SecurityRule
{
    /**
     * @return the rights matched by this rule
     */
    Set<Right> getRights();

    /**
     * @return the references of the users matched by this rule, a {@code null} element standing for the guest user
     */
    Collection<DocumentReference> getUsers();

    /**
     * @return the references of the groups matched by this rule
     */
    Collection<DocumentReference> getGroups();
}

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

import org.xwiki.model.reference.DocumentReference;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.stability.Unstable;

/**
 * A {@link SecurityRule} that lists the groups it matches. The settlement of the rights of a user then checks the
 * groups of the rule against the groups of the user, instead of calling {@link #match(GroupSecurityReference)} for
 * each group of the user, which is expensive for users in many groups. Implementing this interface is optional: it only
 * makes the evaluation of the rule faster.
 * <p>
 * The list must be exact: {@link #match(GroupSecurityReference)} must return {@code true} exactly for the groups whose
 * original reference ({@link GroupSecurityReference#getOriginalReference()}) is in {@link #getGroups()}.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
@Unstable
public interface GroupListingSecurityRule extends SecurityRule
{
    /**
     * @return the references of the groups matched by this rule, empty if it doesn't match any group
     */
    Collection<DocumentReference> getGroups();
}

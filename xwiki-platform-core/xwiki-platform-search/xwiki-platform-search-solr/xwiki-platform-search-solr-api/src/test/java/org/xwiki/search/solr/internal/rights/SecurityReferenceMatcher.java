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
package org.xwiki.search.solr.internal.rights;

import org.mockito.ArgumentMatcher;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.security.SecurityReference;

import static org.mockito.ArgumentMatchers.argThat;

/**
 * Matches a {@link SecurityReference} by its original reference.
 *
 * @version $Id$
 */
final class SecurityReferenceMatcher implements ArgumentMatcher<SecurityReference>
{
    private final EntityReference reference;

    private SecurityReferenceMatcher(EntityReference reference)
    {
        this.reference = reference;
    }

    static SecurityReference of(EntityReference reference)
    {
        return argThat(new SecurityReferenceMatcher(reference));
    }

    @Override
    public boolean matches(SecurityReference argument)
    {
        return argument != null && this.reference.equals(argument.getOriginalReference());
    }
}

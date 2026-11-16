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

import java.util.Set;

import org.xwiki.model.EntityType;

/**
 * Registers custom rights for a test and removes them afterwards, so that they don't affect the other tests of the
 * same JVM (XWiki itself never unregisters rights, so only this package can).
 *
 * @version $Id$
 */
public final class TestRights
{
    private TestRights()
    {
    }

    /**
     * Register a custom right of documents, spaces and wikis, implied by the admin and programming rights, denied by
     * default and denied on ties.
     *
     * @param name the name of the right
     * @param impliedRights the rights the new right implies
     * @return the new right
     */
    public static Right register(String name, Set<Right> impliedRights)
    {
        return new Right(new RightDescription()
        {
            @Override
            public String getName()
            {
                return name;
            }

            @Override
            public Set<Right> getImpliedRights()
            {
                return impliedRights;
            }

            @Override
            public Set<EntityType> getTargetedEntityType()
            {
                return Right.WIKI_SPACE_DOCUMENT;
            }

            @Override
            public boolean getInheritanceOverridePolicy()
            {
                return false;
            }

            @Override
            public RuleState getDefaultState()
            {
                return RuleState.DENY;
            }

            @Override
            public RuleState getTieResolutionPolicy()
            {
                return RuleState.DENY;
            }

            @Override
            public boolean isReadOnly()
            {
                return false;
            }
        }, Set.of(Right.ADMIN, Right.PROGRAM));
    }

    /**
     * @param right a right registered with {@link #register(String, Set)}
     */
    public static void unregister(Right right)
    {
        right.unregister();
    }
}

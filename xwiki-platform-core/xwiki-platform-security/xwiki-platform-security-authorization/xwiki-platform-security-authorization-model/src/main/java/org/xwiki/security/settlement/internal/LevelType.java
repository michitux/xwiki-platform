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

import org.xwiki.model.EntityType;
import org.xwiki.security.SecurityReference;

/**
 * The type of a level of the entity hierarchy, which decides which rights are enabled at that level.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public enum LevelType
{
    /** The main wiki, which is the root of the hierarchy (the "farm" level of XWiki's authorization). */
    MAIN_WIKI,

    /** A sub-wiki. */
    WIKI,

    /** A space. */
    SPACE,

    /** A document. */
    DOCUMENT;

    /**
     * @param type the type of an entity
     * @return the type of level of the entities of that type that aren't the main wiki, {@code null} if such entities
     *     aren't levels of the hierarchy
     */
    public static LevelType of(EntityType type)
    {
        if (type == null) {
            return null;
        }
        switch (type) {
            case WIKI:
                return WIKI;
            case SPACE:
                return SPACE;
            case DOCUMENT:
                return DOCUMENT;
            default:
                return null;
        }
    }

    /**
     * @param reference the security reference of a level of the hierarchy
     * @return the type of the level
     */
    public static LevelType of(SecurityReference reference)
    {
        EntityType type = reference.getSecurityType();
        return type == SecurityReference.FARM ? MAIN_WIKI : of(type);
    }
}

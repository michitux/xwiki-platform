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

import java.util.List;

/**
 * A wiki, space or document that declares rights, or a wiki without rules (every wiki of the index is an entity, as
 * the wiki of an entity decides the default access of local users of other wikis).
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RightsEntity
{
    private final String key;

    private final String wikiKey;

    private final EntityKeys.Kind kind;

    private final List<EntityRule> rules;

    private final boolean opaque;

    private final int parent;

    /**
     * @param key the key of the entity
     * @param rules the rules of the entity, in their evaluation order
     * @param opaque {@code true} if some rules of the entity can't be evaluated, so that the view right is denied on it
     *     and on everything below
     * @param parent the index of the nearest entity containing this one, -1 for a wiki
     */
    public RightsEntity(String key, List<EntityRule> rules, boolean opaque, int parent)
    {
        this.key = key;
        this.wikiKey = EntityKeys.getWikiKey(key);
        this.kind = EntityKeys.getKind(key);
        this.rules = rules;
        this.opaque = opaque;
        this.parent = parent;
    }

    /**
     * @return the key of the entity
     */
    public String getKey()
    {
        return this.key;
    }

    /**
     * @return the key of the wiki of the entity
     */
    public String getWikiKey()
    {
        return this.wikiKey;
    }

    /**
     * @return the kind of entity
     */
    public EntityKeys.Kind getKind()
    {
        return this.kind;
    }

    /**
     * @return the rules of the entity, in their evaluation order
     */
    public List<EntityRule> getRules()
    {
        return this.rules;
    }

    /**
     * @return {@code true} if some rules of the entity can't be evaluated
     */
    public boolean isOpaque()
    {
        return this.opaque;
    }

    /**
     * @return the index of the nearest entity containing this one, -1 for a wiki
     */
    public int getParent()
    {
        return this.parent;
    }
}

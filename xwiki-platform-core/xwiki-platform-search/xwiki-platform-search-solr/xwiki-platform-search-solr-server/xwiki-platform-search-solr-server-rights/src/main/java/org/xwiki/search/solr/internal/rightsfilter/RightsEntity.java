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

import org.xwiki.model.reference.WikiReference;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.settlement.internal.LevelType;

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

    private final WikiReference wikiReference;

    private final LevelType levelType;

    private final List<SecurityRule> rules;

    private final boolean opaque;

    private final int parent;

    /**
     * @param key the key of the entity
     * @param rules the rules the entity declares that can be evaluated, in their order
     * @param opaque {@code true} if the entity also declares rules that can't be evaluated
     * @param parent the index of the closest entity containing it, or -1 if there's none (the main wiki, which
     *     contains the other wikis, isn't a parent)
     */
    public RightsEntity(String key, List<SecurityRule> rules, boolean opaque, int parent)
    {
        this.key = key;
        this.wikiReference = EntityKeys.getWikiReference(key);
        this.levelType = EntityKeys.getLevelType(key);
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
     * @return the reference of the wiki of the entity
     */
    public WikiReference getWikiReference()
    {
        return this.wikiReference;
    }

    /**
     * @return the type of level of the entity in the hierarchy
     */
    public LevelType getLevelType()
    {
        return this.levelType;
    }

    /**
     * @return {@code true} if the entity is a document
     */
    public boolean isDocument()
    {
        return this.levelType == LevelType.DOCUMENT;
    }

    /**
     * @return the rules the entity declares that can be evaluated, in their order
     */
    public List<SecurityRule> getRules()
    {
        return this.rules;
    }

    /**
     * @return {@code true} if the entity also declares rules that can't be evaluated, which hides it and what it
     *     contains
     */
    public boolean isOpaque()
    {
        return this.opaque;
    }

    /**
     * @return the index of the closest entity containing it, or -1 if there's none
     */
    public int getParent()
    {
        return this.parent;
    }
}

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

import org.xwiki.security.authorization.SecurityRule;

/**
 * A rule indexed in the {@code acl_rules} field, shared by all the rows indexing it (see {@link RuleDictionary}).
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class IndexedRule
{
    private final Object dictionaryKey;

    private final String entityKey;

    private final int sequence;

    private final String encoded;

    private final SecurityRule rule;

    /** The number of rows of the known segments holding the rule, deleted or not. */
    private int references;

    /** The number of live rows holding the rule. */
    private int liveRows;

    IndexedRule(Object dictionaryKey, String entityKey, int sequence, String encoded, SecurityRule rule)
    {
        this.dictionaryKey = dictionaryKey;
        this.entityKey = entityKey;
        this.sequence = sequence;
        this.encoded = encoded;
        this.rule = rule;
    }

    Object getDictionaryKey()
    {
        return this.dictionaryKey;
    }

    /**
     * @return the key of the entity the rule belongs to
     */
    public String getEntityKey()
    {
        return this.entityKey;
    }

    /**
     * @return the position of the rule among the rules of the entity
     */
    public int getSequence()
    {
        return this.sequence;
    }

    /**
     * @return the indexed value of the rule
     */
    public String getEncoded()
    {
        return this.encoded;
    }

    /**
     * @return the decoded rule, {@code null} if it can't be evaluated, which denies the view right on its entity
     */
    public SecurityRule getRule()
    {
        return this.rule;
    }

    int retain()
    {
        return ++this.references;
    }

    int release()
    {
        return --this.references;
    }

    void addLiveRows(int delta)
    {
        this.liveRows += delta;
    }

    boolean isLive()
    {
        return this.liveRows > 0;
    }
}

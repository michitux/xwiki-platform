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

import java.util.Collection;

import org.xwiki.security.authorization.SecurityRule;

/**
 * The rules of one level of the entity hierarchy.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class SettlementLevel
{
    private final long enabledRights;

    private final Collection<? extends SecurityRule> rules;

    /**
     * @param enabledRights the rights enabled at this level, as a mask of {@link RightTable} indexes
     * @param rules the rules of this level, in the order in which they are evaluated
     */
    public SettlementLevel(long enabledRights, Collection<? extends SecurityRule> rules)
    {
        this.enabledRights = enabledRights;
        this.rules = rules;
    }

    /**
     * @return the rights enabled at this level, as a mask of {@link RightTable} indexes
     */
    public long getEnabledRights()
    {
        return this.enabledRights;
    }

    /**
     * @return the rules of this level, in the order in which they are evaluated
     */
    public Collection<? extends SecurityRule> getRules()
    {
        return this.rules;
    }
}

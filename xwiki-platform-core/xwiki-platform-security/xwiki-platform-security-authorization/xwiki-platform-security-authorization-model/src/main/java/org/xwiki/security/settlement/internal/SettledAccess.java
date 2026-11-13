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

import org.xwiki.security.authorization.RuleState;

/**
 * The access resulting from a settlement, as masks of {@link RightTable} indexes.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class SettledAccess
{
    private long allowed;

    private long denied;

    /**
     * @param right the index of the right in the {@link RightTable}
     * @return the state of the right
     */
    public RuleState get(int right)
    {
        long bit = 1L << right;
        if ((this.denied & bit) != 0) {
            return RuleState.DENY;
        }
        if ((this.allowed & bit) != 0) {
            return RuleState.ALLOW;
        }
        return RuleState.UNDETERMINED;
    }

    /**
     * @return the allowed rights, as a mask of {@link RightTable} indexes
     */
    public long getAllowed()
    {
        return this.allowed;
    }

    /**
     * @return the denied rights, as a mask of {@link RightTable} indexes
     */
    public long getDenied()
    {
        return this.denied;
    }

    void set(int right, RuleState state)
    {
        switch (state) {
            case ALLOW:
                allow(right);
                break;
            case DENY:
                deny(right);
                break;
            default:
                clear(right);
                break;
        }
    }

    void allow(int right)
    {
        long bit = 1L << right;
        this.allowed |= bit;
        this.denied &= ~bit;
    }

    void deny(int right)
    {
        long bit = 1L << right;
        this.denied |= bit;
        this.allowed &= ~bit;
    }

    private void clear(int right)
    {
        long bit = 1L << right;
        this.allowed &= ~bit;
        this.denied &= ~bit;
    }
}

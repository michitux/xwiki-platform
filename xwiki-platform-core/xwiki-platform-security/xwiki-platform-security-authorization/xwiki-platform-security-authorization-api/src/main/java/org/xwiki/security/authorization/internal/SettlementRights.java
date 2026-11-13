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
package org.xwiki.security.authorization.internal;

import java.util.ArrayList;
import java.util.List;

import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.SettledAccess;

/**
 * A snapshot of the registered {@link Right}s as a {@link RightTable}, in their registration order.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class SettlementRights
{
    private static volatile SettlementRights current;

    private final List<Right> registeredRights;

    private final RightTable table;

    private SettlementRights(List<Right> registeredRights)
    {
        this.registeredRights = registeredRights;
        this.table = new RightTable(registeredRights);
    }

    /**
     * @return the snapshot of the currently registered rights
     */
    public static SettlementRights get()
    {
        SettlementRights snapshot = current;
        List<Right> registeredRights = Right.values();
        if (snapshot == null || !snapshot.isCurrent(registeredRights)) {
            snapshot = new SettlementRights(new ArrayList<>(registeredRights));
            current = snapshot;
        }
        return snapshot;
    }

    private boolean isCurrent(List<Right> registeredRights)
    {
        // Registering or unregistering a right always changes the list of rights (which is also when the implied
        // rights of existing rights can change).
        if (registeredRights.size() != this.registeredRights.size()) {
            return false;
        }
        for (int i = 0; i < registeredRights.size(); i++) {
            if (registeredRights.get(i) != this.registeredRights.get(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return the table of the registered rights
     */
    public RightTable getTable()
    {
        return this.table;
    }

    /**
     * @param settledAccess the result of a settlement over {@link #getTable()}
     * @return the same access, for XWiki's rights
     */
    public XWikiSecurityAccess toSecurityAccess(SettledAccess settledAccess)
    {
        XWikiSecurityAccess access = new XWikiSecurityAccess();
        for (int i = 0; i < this.table.size(); i++) {
            RuleState state = settledAccess.get(i);
            if (state != RuleState.UNDETERMINED) {
                RightDescription right = this.table.get(i);
                access.set((Right) right, state);
            }
        }
        return access;
    }
}

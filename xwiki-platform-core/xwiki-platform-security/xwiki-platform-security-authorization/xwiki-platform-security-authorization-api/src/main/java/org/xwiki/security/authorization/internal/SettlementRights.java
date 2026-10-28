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
import java.util.Collection;
import java.util.List;

import org.xwiki.model.EntityType;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.authorization.GroupListingSecurityRule;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.settlement.internal.AccessState;
import org.xwiki.security.settlement.internal.LevelType;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.RuleAdapter;
import org.xwiki.security.settlement.internal.SettledAccess;

/**
 * A snapshot of the registered {@link Right}s as a {@link RightTable}, with the adapter that lets the shared
 * settlement evaluate XWiki's {@link SecurityRule}s. The index of a right in the table is its ordinal.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class SettlementRights
{
    private static volatile SettlementRights current;

    private final List<Right> registeredRights;

    private final Right[] rights;

    private final RightTable table;

    private final RuleAdapter<SecurityRule, UserSecurityReference, GroupSecurityReference> adapter =
        new SecurityRuleAdapter();

    /**
     * Lets the settlement evaluate {@link SecurityRule}s.
     */
    private final class SecurityRuleAdapter
        implements RuleAdapter<SecurityRule, UserSecurityReference, GroupSecurityReference>
    {
        @Override
        public AccessState getState(SecurityRule rule)
        {
            return toAccessState(rule.getState());
        }

        @Override
        public boolean matchRight(SecurityRule rule, int right)
        {
            Right xwikiRight = rights[right];
            return xwikiRight != null && rule.match(xwikiRight);
        }

        @Override
        public boolean matchUser(SecurityRule rule, UserSecurityReference user)
        {
            return rule.match(user);
        }

        @Override
        public boolean matchGroup(SecurityRule rule, GroupSecurityReference group)
        {
            return rule.match(group);
        }

        @Override
        public Collection<?> getGroupKeys(SecurityRule rule)
        {
            return rule instanceof GroupListingSecurityRule listingRule ? listingRule.getGroups() : null;
        }

        @Override
        public Object getGroupKey(GroupSecurityReference group)
        {
            return group.getOriginalReference();
        }
    }

    private SettlementRights(List<Right> registeredRights)
    {
        this.registeredRights = registeredRights;

        int size = 0;
        for (Right right : registeredRights) {
            size = Math.max(size, right.ordinal() + 1);
        }
        this.rights = new Right[size];
        for (Right right : registeredRights) {
            this.rights[right.ordinal()] = right;
        }

        RightTable.Builder builder = new RightTable.Builder();
        for (Right right : this.rights) {
            if (right != null) {
                List<LevelType> levels = new ArrayList<>();
                for (LevelType level : LevelType.values()) {
                    if (Right.getEnabledRights(toEntityType(level)).contains(right)) {
                        levels.add(level);
                    }
                }
                builder.add(right.getName(), toAccessState(right.getDefaultState()),
                    toAccessState(right.getTieResolutionPolicy()), right.getInheritanceOverridePolicy(), levels);
            } else {
                // Placeholder for the ordinal of an unregistered right, which no rule can match.
                builder.add("", AccessState.DENY, AccessState.DENY, true, List.of());
            }
        }
        for (Right right : registeredRights) {
            builder.setImpliedRights(right.ordinal(), toMask(right.getImpliedRights()));
        }
        this.table = builder.build();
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
     * @return the adapter that lets the settlement evaluate {@link SecurityRule}s
     */
    public RuleAdapter<SecurityRule, UserSecurityReference, GroupSecurityReference> getAdapter()
    {
        return this.adapter;
    }

    /**
     * @param reference the reference of a level of the entity hierarchy
     * @return the rights enabled at that level, as a mask of {@link RightTable} indexes
     */
    public long getEnabledRights(SecurityReference reference)
    {
        return toMask(Right.getEnabledRights(reference.getSecurityType()));
    }

    /**
     * @param settledAccess the result of a settlement
     * @return the same access, for XWiki's rights
     */
    public XWikiSecurityAccess toSecurityAccess(SettledAccess settledAccess)
    {
        XWikiSecurityAccess access = new XWikiSecurityAccess();
        for (Right right : this.rights) {
            if (right != null) {
                AccessState state = settledAccess.get(right.ordinal());
                if (state != AccessState.UNDETERMINED) {
                    access.set(right, state == AccessState.ALLOW ? RuleState.ALLOW : RuleState.DENY);
                }
            }
        }

        return access;
    }

    /**
     * @param level the type of a level
     * @return the security type of the references of that level (see {@link SecurityReference#getSecurityType()})
     */
    public static EntityType toEntityType(LevelType level)
    {
        switch (level) {
            case MAIN_WIKI:
                return SecurityReference.FARM;
            case WIKI:
                return EntityType.WIKI;
            case SPACE:
                return EntityType.SPACE;
            default:
                return EntityType.DOCUMENT;
        }
    }

    private static long toMask(Iterable<Right> rights)
    {
        long mask = 0;
        if (rights != null) {
            for (Right right : rights) {
                mask |= 1L << right.ordinal();
            }
        }

        return mask;
    }

    private static AccessState toAccessState(RuleState state)
    {
        switch (state) {
            case ALLOW:
                return AccessState.ALLOW;
            case DENY:
                return AccessState.DENY;
            default:
                return AccessState.UNDETERMINED;
        }
    }
}

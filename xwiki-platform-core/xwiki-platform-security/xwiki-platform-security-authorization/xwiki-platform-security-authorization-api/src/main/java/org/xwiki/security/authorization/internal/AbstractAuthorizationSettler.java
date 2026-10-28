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
import java.util.Deque;
import java.util.List;

import org.apache.commons.lang3.builder.ToStringBuilder;
import org.xwiki.model.EntityType;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.authorization.AuthorizationSettler;
import org.xwiki.security.authorization.SecurityAccess;
import org.xwiki.security.authorization.SecurityAccessEntry;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SecurityRuleEntry;
import org.xwiki.security.internal.GroupSecurityEntry;
import org.xwiki.security.settlement.internal.AbstractSettlement;
import org.xwiki.security.settlement.internal.SettledAccess;
import org.xwiki.security.settlement.internal.SettlementLevel;
import org.xwiki.text.XWikiToStringBuilder;

/**
 * Abstract super class for right resolvers.
 * @version $Id$
 * @since 4.0M2
 */
abstract class AbstractAuthorizationSettler implements AuthorizationSettler
{
    /**
     * Private implementation of the {@link SecurityAccessEntry}.
     */
    private final class InternalSecurityAccessEntry extends AbstractSecurityAccessEntry implements GroupSecurityEntry
    {
        /**
         * User reference.
         */
        private UserSecurityReference userReference;

        /**
         * Entity reference.
         */
        private final SecurityReference reference;

        /**
         * Security access.
         */
        private final SecurityAccess access;

        /**
         * @param user User reference
         * @param reference Entity reference
         * @param access access
         */
        InternalSecurityAccessEntry(UserSecurityReference user, SecurityReference reference,
            SecurityAccess access)
        {
            this.userReference = user;
            this.reference = reference;
            this.access = access;
        }

        @Override
        public UserSecurityReference getUserReference()
        {
            return this.userReference;
        }

        @Override
        public void setGroupReference(GroupSecurityReference reference)
        {
            this.userReference = reference;
        }
        
        @Override
        public SecurityAccess getAccess()
        {
            return this.access;
        }

        @Override
        public SecurityReference getReference()
        {
            return this.reference;
        }

        @Override
        public String toString()
        {
            ToStringBuilder builder = new XWikiToStringBuilder(this);
            builder.append("user", this.userReference);
            builder.append("entity", this.reference);
            builder.append("access", this.access);

            return builder.toString();
        }
    }

    @Override
    public SecurityAccessEntry settle(UserSecurityReference user,
        Collection<GroupSecurityReference> groups, Deque<SecurityRuleEntry> ruleEntries)
    {
        SettlementRights rights = SettlementRights.get();
        SecurityReference reference = null;
        List<SettlementLevel<SecurityRule>> levels = new ArrayList<>(ruleEntries.size());

        for (SecurityRuleEntry entry : ruleEntries) {
            if (!entry.isEmpty()) {
                // Chose the highest possible level to store the resulting access
                if (reference == null) {
                    reference = entry.getReference();
                }
                levels.add(new SettlementLevel<>(rights.getEnabledRights(entry.getReference()), entry.getRules()));
            }
            if (reference == null && entry.getReference().getType() == EntityType.WIKI) {
                reference = entry.getReference();
            }
        }

        // Deny all by default for users from another wiki.
        boolean denyUndetermined = !user.isGlobal() && reference != null
            && !user.getOriginalReference().getWikiReference().equals(reference.extractReference(EntityType.WIKI));

        SettledAccess access =
            getSettlement(rights).settle(rights.getTable(), user, groups, levels, denyUndetermined);

        return new InternalSecurityAccessEntry(user, reference, rights.toSecurityAccess(access));
    }

    /**
     * @param rights the registered rights
     * @return the settlement to use, which computes the access of each level
     */
    protected abstract AbstractSettlement<SecurityRule, UserSecurityReference, GroupSecurityReference> getSettlement(
        SettlementRights rights);
}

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
package org.xwiki.search.solr.internal.rightsfilter.contract;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

import org.xwiki.model.EntityType;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.RuleState;

/**
 * A right received by the search core with a clause. It's not registered as a {@link Right}, so it only gives its
 * implied rights as descriptions.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class ClauseRight implements RightDescription
{
    private final String name;

    private final RuleState defaultState;

    private final RuleState tieResolutionPolicy;

    private final boolean inheritanceOverridePolicy;

    private final Set<EntityType> targetedEntityTypes;

    private final Set<RightDescription> impliedRights = new LinkedHashSet<>();

    /**
     * @param name the name of the right
     * @param defaultState the state of the right when no rule decides it
     * @param tieResolutionPolicy the state of the right when rules of the same priority conflict
     * @param inheritanceOverridePolicy {@code false} if an allow at a less specific level overrides a deny at a more
     *     specific level
     * @param targetedEntityTypes the types of the entities where the right is enabled, {@code null} for the main
     *     wiki only
     */
    public ClauseRight(String name, RuleState defaultState, RuleState tieResolutionPolicy,
        boolean inheritanceOverridePolicy, Set<EntityType> targetedEntityTypes)
    {
        this.name = name;
        this.defaultState = defaultState;
        this.tieResolutionPolicy = tieResolutionPolicy;
        this.inheritanceOverridePolicy = inheritanceOverridePolicy;
        this.targetedEntityTypes = targetedEntityTypes != null ? Set.copyOf(targetedEntityTypes) : null;
    }

    void addImpliedRight(RightDescription right)
    {
        this.impliedRights.add(right);
    }

    @Override
    public String getName()
    {
        return this.name;
    }

    @Override
    public RuleState getDefaultState()
    {
        return this.defaultState;
    }

    @Override
    public RuleState getTieResolutionPolicy()
    {
        return this.tieResolutionPolicy;
    }

    @Override
    public boolean getInheritanceOverridePolicy()
    {
        return this.inheritanceOverridePolicy;
    }

    /**
     * Not supported: the right isn't registered, so its implied rights aren't {@link Right}s.
     *
     * @return nothing
     * @throws UnsupportedOperationException always, use {@link #getImpliedRightDescriptions()}
     */
    @Override
    public Set<Right> getImpliedRights()
    {
        throw new UnsupportedOperationException("Use getImpliedRightDescriptions(), the right [" + this.name
            + "] isn't registered");
    }

    @Override
    public Set<RightDescription> getImpliedRightDescriptions()
    {
        return Collections.unmodifiableSet(this.impliedRights);
    }

    @Override
    public Set<EntityType> getTargetedEntityType()
    {
        return this.targetedEntityTypes;
    }

    @Override
    public boolean isReadOnly()
    {
        // Not part of the clause: the read-only mode of the wiki doesn't affect search results.
        return true;
    }

    @Override
    public String toString()
    {
        return this.name;
    }
}

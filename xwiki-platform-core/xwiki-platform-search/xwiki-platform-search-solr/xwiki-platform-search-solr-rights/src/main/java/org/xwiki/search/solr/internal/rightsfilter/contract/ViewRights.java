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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.xwiki.security.authorization.RightDescription;

/**
 * Selects the rights that the search core needs to settle the view right: view, and every right from which view can
 * be reached through implications. Within a level, an allowed right passes its policies to the rights it implies, and
 * those to the rights they imply, so a right that only implies view indirectly can still change its state. The other
 * rights can't affect view.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class ViewRights
{
    /** The name of the view right. */
    public static final String VIEW = "view";

    private ViewRights()
    {
    }

    /**
     * @param rights the registered rights, in the order in which they are evaluated
     * @return view and the rights from which view can be reached through implications, in the same order
     */
    public static List<RightDescription> select(List<? extends RightDescription> rights)
    {
        Set<String> reaching = new HashSet<>();
        reaching.add(VIEW);
        // Each pass adds the rights implying a right already selected, until no right is added.
        boolean added = true;
        while (added) {
            added = false;
            for (RightDescription right : rights) {
                if (!reaching.contains(right.getName()) && right.getImpliedRightDescriptions().stream()
                    .anyMatch(implied -> reaching.contains(implied.getName()))) {
                    reaching.add(right.getName());
                    added = true;
                }
            }
        }
        List<RightDescription> selected = new ArrayList<>();
        for (RightDescription right : rights) {
            if (reaching.contains(right.getName())) {
                selected.add(right);
            }
        }
        return selected;
    }
}

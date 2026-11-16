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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.GroupSecurityReference;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.UserSecurityReference;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SimplePortableSecurityRule;
import org.xwiki.security.settlement.internal.AbstractSettlement;
import org.xwiki.security.settlement.internal.DefaultSettlement;
import org.xwiki.security.settlement.internal.LevelType;
import org.xwiki.security.settlement.internal.PrioritizingSettlement;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.SettlementLevel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Unit tests for {@link ViewRights}.
 *
 * @version $Id$
 */
class ViewRightsTest
{
    private static final String VIEW = "view";

    private static final String ADMIN = "admin";

    private static final String PROGRAMMING = "programming";

    /** A custom right implying view. */
    private static final String DIRECT = "direct";

    /** A custom right implying {@link #DIRECT_LATER}, which implies view, so it only implies view indirectly. */
    private static final String INDIRECT = "indirect";

    /** A custom right implying view, registered after {@link #INDIRECT} and implied by it. */
    private static final String DIRECT_LATER = "directLater";

    private static final SecurityReference MAIN_WIKI = new SecurityReference(new WikiReference("xwiki"));

    private static final List<DocumentReference> USERS = List.of(document("User"), document("Other"));

    private static final List<DocumentReference> GROUPS =
        List.of(document("Group"), document("XWikiAllGroup"), document("OtherGroup"));

    /** The user whose access is settled, member of the first two groups. */
    private static final UserSecurityReference USER = new UserSecurityReference(USERS.get(0), MAIN_WIKI);

    private static final List<GroupSecurityReference> USER_GROUPS =
        GROUPS.subList(0, 2).stream().map(group -> new GroupSecurityReference(group, MAIN_WIKI)).toList();

    /** The level types of a document of a sub-wiki, from the document to the main wiki. */
    private static final List<LevelType> LEVEL_TYPES =
        List.of(LevelType.DOCUMENT, LevelType.SPACE, LevelType.WIKI, LevelType.MAIN_WIKI);

    private static final int CASES = 50_000;

    /**
     * A right as described in a table, with implications by name so that tables can be built from any description.
     */
    private static final class TestRight implements RightDescription
    {
        private final RightDescription description;

        private final Set<RightDescription> impliedRights = new LinkedHashSet<>();

        TestRight(RightDescription description)
        {
            this.description = description;
        }

        @Override
        public String getName()
        {
            return this.description.getName();
        }

        @Override
        public RuleState getDefaultState()
        {
            return this.description.getDefaultState();
        }

        @Override
        public RuleState getTieResolutionPolicy()
        {
            return this.description.getTieResolutionPolicy();
        }

        @Override
        public boolean getInheritanceOverridePolicy()
        {
            return this.description.getInheritanceOverridePolicy();
        }

        @Override
        public Set<Right> getImpliedRights()
        {
            throw new UnsupportedOperationException();
        }

        @Override
        public Set<RightDescription> getImpliedRightDescriptions()
        {
            return this.impliedRights;
        }

        @Override
        public Set<EntityType> getTargetedEntityType()
        {
            return this.description.getTargetedEntityType();
        }

        @Override
        public boolean isReadOnly()
        {
            return false;
        }

        @Override
        public String toString()
        {
            return getName();
        }
    }

    private static DocumentReference document(String name)
    {
        return new DocumentReference("xwiki", "XWiki", name);
    }

    /**
     * @return the standard rights, followed by custom rights registered with the default rights implying them (admin
     *     and programming), as XWiki registers them
     */
    private static List<RightDescription> fullRights()
    {
        Map<String, TestRight> rights = new LinkedHashMap<>();
        for (Right right : Right.values()) {
            rights.put(right.getName(), new TestRight(right));
        }
        for (Right right : Right.values()) {
            for (Right implied : right.getImpliedRights() != null ? right.getImpliedRights() : Set.<Right>of()) {
                rights.get(right.getName()).impliedRights.add(rights.get(implied.getName()));
            }
        }
        addCustomRight(rights, DIRECT, RuleState.DENY, true, VIEW);
        addCustomRight(rights, INDIRECT, RuleState.ALLOW, false);
        addCustomRight(rights, DIRECT_LATER, RuleState.DENY, true, VIEW);
        rights.get(INDIRECT).impliedRights.add(rights.get(DIRECT_LATER));
        return List.copyOf(rights.values());
    }

    private static void addCustomRight(Map<String, TestRight> rights, String name, RuleState tieResolutionPolicy,
        boolean inheritanceOverridePolicy, String... impliedRights)
    {
        TestRight right = new TestRight(new ClauseRight(name, RuleState.DENY, tieResolutionPolicy,
            inheritanceOverridePolicy, Right.WIKI_SPACE_DOCUMENT));
        for (String implied : impliedRights) {
            right.impliedRights.add(rights.get(implied));
        }
        rights.put(name, right);
        rights.get(ADMIN).impliedRights.add(right);
        rights.get(PROGRAMMING).impliedRights.add(right);
    }

    /**
     * @return view and the rights implying it directly, which isn't enough
     */
    private static List<RightDescription> directImpliers(List<RightDescription> rights)
    {
        return rights.stream().filter(right -> right.getName().equals(VIEW)
            || right.getImpliedRightDescriptions().stream().anyMatch(implied -> implied.getName().equals(VIEW)))
            .toList();
    }

    /**
     * @return the table the search core decodes from the clause
     */
    private static RightTable clauseTable(List<? extends RightDescription> rights)
    {
        return new RightTable(RightsTableCodec.decode(RightsTableCodec.encode(rights)));
    }

    private static List<List<SecurityRule>> randomLevels(Random random, List<String> rightNames)
    {
        List<List<SecurityRule>> levels = new ArrayList<>();
        int depth = 1 + random.nextInt(LEVEL_TYPES.size());
        for (int level = 0; level < depth; level++) {
            List<SecurityRule> rules = new ArrayList<>();
            int ruleCount = random.nextInt(4);
            for (int rule = 0; rule < ruleCount; rule++) {
                Set<String> rights = new HashSet<>();
                int rightCount = 1 + random.nextInt(2);
                for (int right = 0; right < rightCount; right++) {
                    rights.add(rightNames.get(random.nextInt(rightNames.size())));
                }
                List<DocumentReference> users =
                    random.nextInt(3) == 0 ? List.of(USERS.get(random.nextInt(USERS.size()))) : List.of();
                List<DocumentReference> groups =
                    random.nextInt(3) != 0 ? List.of(GROUPS.get(random.nextInt(GROUPS.size()))) : List.of();
                rules.add(new SimplePortableSecurityRule(random.nextBoolean() ? RuleState.ALLOW : RuleState.DENY,
                    rights, users, groups));
            }
            levels.add(rules);
        }
        return levels;
    }

    private static RuleState settleView(AbstractSettlement settlement, RightTable table,
        List<List<SecurityRule>> levelRules, boolean denyUndetermined)
    {
        // The levels are the last ones of a document of a sub-wiki, so that a single level is the main wiki.
        List<SettlementLevel> levels = new ArrayList<>();
        int first = LEVEL_TYPES.size() - levelRules.size();
        for (int level = 0; level < levelRules.size(); level++) {
            levels.add(new SettlementLevel(table.getEnabledRights(LEVEL_TYPES.get(first + level)),
                levelRules.get(level)));
        }
        return settlement.settle(table, USER, USER_GROUPS, levels, denyUndetermined).get(table.indexOf(VIEW));
    }

    /**
     * Counts the random cases where view is settled differently with the full table and with the given trimming of it.
     */
    private static int countDifferences(Function<List<RightDescription>, List<RightDescription>> trimming)
    {
        List<RightDescription> rights = fullRights();
        RightTable fullTable = new RightTable(rights);
        RightTable trimmedTable = clauseTable(trimming.apply(rights));
        List<String> rightNames = rights.stream().map(RightDescription::getName).toList();
        Random random = new Random(42);
        int differences = 0;
        for (int i = 0; i < CASES; i++) {
            List<List<SecurityRule>> levels = randomLevels(random, rightNames);
            boolean denyUndetermined = random.nextInt(4) == 0;
            for (AbstractSettlement settlement : List.of(new DefaultSettlement(), new PrioritizingSettlement())) {
                if (settleView(settlement, fullTable, levels, denyUndetermined)
                    != settleView(settlement, trimmedTable, levels, denyUndetermined))
                {
                    differences++;
                }
            }
        }
        return differences;
    }

    @Test
    void selectKeepsTheRightsReachingViewInOrder()
    {
        List<String> selected =
            ViewRights.select(fullRights()).stream().map(RightDescription::getName).toList();

        assertEquals(List.of(VIEW, "edit", "delete", "creator", ADMIN, PROGRAMMING, DIRECT, INDIRECT, DIRECT_LATER),
            selected);
    }

    @Test
    void selectedRightsSettleViewLikeAllRights()
    {
        assertEquals(0, countDifferences(ViewRights::select));
    }

    @Test
    void directImpliersAreNotEnough()
    {
        // Shows that the random cases reach the rules for which the indirect implications matter.
        assertNotEquals(0, countDifferences(ViewRightsTest::directImpliers));
    }
}

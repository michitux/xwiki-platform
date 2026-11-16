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

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SimplePortableSecurityRule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link EntityTree}: a tree updated with random changes of rules must give the same hierarchy as a
 * tree built from scratch, and keep only the verdicts that can't have changed.
 *
 * @version $Id$
 */
class EntityTreeTest
{
    private static final SecurityRule RULE =
        new SimplePortableSecurityRule(RuleState.ALLOW, Set.of("view"), List.of(), List.of());

    /** The entities that can declare rules, including keys that need escaping. */
    private static final List<String> ENTITIES = List.of("xwiki:", "sub:", "xwiki:A.", "xwiki:A.B.", "xwiki:A\\.B.",
        "xwiki:AB.", "xwiki:A.B.C.", "sub:A.", "sub:A.B.", "xwiki:A.B.Page", "xwiki:A\\.B.Page", "xwiki:A.Page",
        "xwiki:A\\\\.Page", "xwiki:AB.Page", "xwiki:A.B", "xwiki:A.B.C.Page", "sub:A.B.C.Page", "sub:A.Page");

    /** The documents of the rows. */
    private static final List<String> DOCUMENTS = List.of("xwiki:A.B.Page", "xwiki:A\\.B.Page", "xwiki:A.Page",
        "xwiki:A\\\\.Page", "xwiki:AB.Page", "xwiki:A.B", "xwiki:A.B.C.Page", "xwiki:A.B.C.Other", "sub:A.B.C.Page",
        "sub:A.Page", "sub:Other.Page", "xwiki:Other.Page", "third:Main.Page");

    private static final List<String> WIKIS = List.of("xwiki:", "sub:", "third:");

    private static final int STEPS = 300;

    /**
     * The live rules of the entities, changed by the test.
     */
    private static final class TestLiveRules implements EntityTree.LiveRules
    {
        private final Map<String, List<IndexedRule>> rules = new HashMap<>();

        @Override
        public List<IndexedRule> get(String entityKey)
        {
            return this.rules.getOrDefault(entityKey, List.of());
        }

        @Override
        public Collection<String> getEntityKeys()
        {
            return this.rules.keySet();
        }

        void set(String entityKey, List<IndexedRule> entityRules)
        {
            if (entityRules.isEmpty()) {
                this.rules.remove(entityKey);
            } else {
                this.rules.put(entityKey, entityRules);
            }
        }
    }

    private static List<IndexedRule> randomRules(Random random, String entityKey)
    {
        int count = random.nextInt(3);
        List<IndexedRule> rules = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            // Some rules can't be evaluated, which makes the entity opaque.
            SecurityRule rule = random.nextInt(5) == 0 ? null : RULE;
            rules.add(new IndexedRule(new Object(), entityKey, i, "rule", rule));
        }
        return rules;
    }

    /**
     * @return what the settlement sees for an entity: the wiki of the entity, then the rules and opacity of the
     *     entity and its ancestors that declare rules, the most specific first
     */
    private static List<Object> getChain(List<RightsEntity> entities, int entityIndex)
    {
        List<Object> chain = new ArrayList<>();
        if (entityIndex < 0) {
            return chain;
        }
        chain.add(entities.get(entityIndex).getWikiReference());
        for (int index = entityIndex; index >= 0; index = entities.get(index).getParent()) {
            RightsEntity entity = entities.get(index);
            if (entity.isOpaque() || !entity.getRules().isEmpty()) {
                chain.add(List.of(entity.getKey(), entity.isOpaque(), entity.getRules()));
            }
        }
        return chain;
    }

    private static List<List<Object>> getTermChains(EntityTree tree, List<BytesRef> terms)
    {
        List<List<Object>> chains = new ArrayList<>();
        EntityTree.Cursor cursor = tree.cursor();
        for (BytesRef term : terms) {
            chains.add(getChain(tree.getEntities(), cursor.entityOf(term)));
        }
        return chains;
    }

    @ParameterizedTest
    @ValueSource(longs = { 1, 2, 3, 4, 5 })
    void incrementalUpdatesMatchAFreshTree(long seed)
    {
        Random random = new Random(seed);
        List<BytesRef> terms = new ArrayList<>();
        // The documents, as sorted terms.
        for (String document : DOCUMENTS) {
            terms.add(new BytesRef(TestKeys.key(document)));
        }
        terms.sort(null);
        TestLiveRules liveRules = new TestLiveRules();
        Set<String> wikiKeys = new TreeSet<>(Set.of(TestKeys.key("sub:")));
        EntityTree tree = new EntityTree();
        tree.apply(Set.of(), wikiKeys, liveRules);

        for (int step = 0; step < STEPS; step++) {
            Set<String> touched = new TreeSet<>();
            if (random.nextInt(10) == 0) {
                // The first rows of a wiki, e.g., of the main wiki after the other wikis.
                wikiKeys.add(TestKeys.key(WIKIS.get(random.nextInt(WIKIS.size()))));
            } else {
                // Rules are indexed on rows, so their wiki has rows.
                String name = ENTITIES.get(random.nextInt(ENTITIES.size()));
                wikiKeys.add(TestKeys.key(name.substring(0, name.indexOf(':') + 1)));
                String key = TestKeys.key(name);
                liveRules.set(key, randomRules(random, key));
                touched.add(key);
            }

            RightsGeneration before = tree.getGeneration();
            List<Integer> added = tree.apply(touched, wikiKeys, liveRules);
            RightsGeneration after = tree.getGeneration();
            EntityTree fresh = new EntityTree();
            assertNull(fresh.apply(new TreeSet<>(liveRules.getEntityKeys()), wikiKeys, liveRules));

            String context = "seed " + seed + ", step " + step;
            // The rows of the documents of the wikis that have rows.
            List<BytesRef> rows = terms.stream()
                .filter(term -> wikiKeys.stream().anyMatch(wiki -> term.utf8ToString().startsWith(wiki))).toList();
            assertEquals(getTermChains(fresh, rows), getTermChains(tree, rows), context);
            if (added != null) {
                for (int entity : added) {
                    assertTrue(entity >= before.getEntities().size(), context);
                }
            }

            // The verdicts kept from the previous generation are the ones of entities whose chain didn't change.
            int[] verdicts = VerdictArrays.create(before.getEntities().size());
            for (int entity = 0; entity < before.getEntities().size(); entity++) {
                VerdictArrays.set(verdicts, entity, VerdictArrays.ALLOW);
            }
            int[] kept = after.getChanges().update(verdicts, before.getNumber(), after.getEntities().size());
            for (int entity = 0; kept != null && entity < before.getEntities().size(); entity++) {
                if (VerdictArrays.get(kept, entity) != VerdictArrays.UNKNOWN) {
                    assertEquals(getChain(before.getEntities(), entity), getChain(after.getEntities(), entity),
                        context + ", entity " + before.getEntities().get(entity).getKey());
                }
            }
        }
    }
}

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

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.NoMergePolicy;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.TieredMergePolicy;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.util.BytesRef;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.security.settlement.internal.AccessState;
import org.xwiki.security.settlement.internal.LevelType;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.RightTableCodec;
import org.xwiki.security.settlement.internal.RuleToken;
import org.xwiki.security.settlement.internal.StringListCodec;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link RightsViewBuilder}: the mapping of the rows to their entities, and what is reused or updated
 * from one searcher to the next.
 *
 * @version $Id$
 */
class RightsViewBuilderTest
{
    private static final String ID = "id";

    private static final String MAIN_WIKI = "xwiki:";

    private static final String SPACE_A = "xwiki:A.";

    private static final String SPACE_A_B = "xwiki:A.B.";

    private static final String MAIN_HOME = "xwiki:Main.WebHome";

    private static final String MAIN_SPACE = "xwiki:Main.";

    private static final String MAIN_PREFERENCES = "xwiki:Main.WebPreferences";

    private static final String SECRET = "xwiki:Main.Secret";

    private static final String GROUP = "xwiki:XWiki.Group";

    private static final String OTHER_GROUP = "xwiki:XWiki.OtherGroup";

    private static final String OTHER_PAGE = "xwiki:Other.Page";

    private static final RightsRequester REQUESTER =
        new RightsRequester("xwiki:XWiki.User", StringListCodec.encode(List.of(GROUP)), MAIN_WIKI,
            RightTableCodec.encode(createRights()));

    private ByteBuffersDirectory directory;

    private IndexWriter writer;

    private DirectoryReader reader;

    private final RightsViewBuilder builder = new RightsViewBuilder();

    @BeforeEach
    void beforeEach() throws IOException
    {
        this.directory = new ByteBuffersDirectory();
        // Without merges, the segments of the previous searchers stay, so that their arrays are reused.
        this.writer = new IndexWriter(this.directory, new IndexWriterConfig().setMergePolicy(NoMergePolicy.INSTANCE));
    }

    @AfterEach
    void afterEach() throws IOException
    {
        if (this.reader != null) {
            this.reader.close();
        }
        this.writer.close();
        this.directory.close();
    }

    private static RightTable createRights()
    {
        RightTable.Builder builder = new RightTable.Builder();
        builder.add("view", AccessState.ALLOW, AccessState.DENY, true, EnumSet.allOf(LevelType.class));
        return builder.build();
    }

    private static String allowView(String key, String group)
    {
        return new RuleToken(key, 0, AccessState.ALLOW, List.of("view"), List.of(), List.of(group)).encode();
    }

    /**
     * Index (or re-index) a row of a document.
     */
    private void index(String id, String docRef, String... rules) throws IOException
    {
        Document document = new Document();
        document.add(new StringField(ID, id, Field.Store.NO));
        document.add(new SortedDocValuesField(RightsViewBuilder.DOCREF_FIELD, new BytesRef(docRef)));
        for (String rule : rules) {
            document.add(new SortedSetDocValuesField(RightsViewBuilder.RULES_FIELD, new BytesRef(rule)));
        }
        this.writer.updateDocument(new Term(ID, id), document);
    }

    private RightsView reopen() throws IOException
    {
        this.writer.flush();
        if (this.reader == null) {
            this.reader = DirectoryReader.open(this.writer);
        } else {
            DirectoryReader newReader = DirectoryReader.openIfChanged(this.reader, this.writer);
            if (newReader != null) {
                this.reader.close();
                this.reader = newReader;
            }
        }
        return this.builder.build(this.reader);
    }

    /**
     * @return the key of the entity of the document in every segment where it has rows, checking that all agree
     */
    private String getEntityKey(RightsView view, String docRef) throws IOException
    {
        List<String> keys = new ArrayList<>();
        for (LeafReaderContext leaf : this.reader.leaves()) {
            SortedDocValues docRefs = DocValues.getSorted(leaf.reader(), RightsViewBuilder.DOCREF_FIELD);
            int ord = docRefs.lookupTerm(new BytesRef(docRef));
            if (ord >= 0) {
                int entity = view.getOrdToEntity(leaf.ord)[ord];
                keys.add(entity < 0 ? null : view.getEntities().get(entity).getKey());
            }
        }
        assertTrue(!keys.isEmpty() && keys.stream().allMatch(key -> Objects.equals(key, keys.get(0))), docRef + keys);
        return keys.get(0);
    }

    /**
     * @return the key of the deepest entity of the view that is the document or one of its ancestors
     */
    private static String getExpectedEntityKey(RightsView view, String docRef)
    {
        if (view.getEntityIndex(docRef) >= 0) {
            return docRef;
        }
        return EntityKeys.getAncestorKeys(docRef).stream().filter(key -> view.getEntityIndex(key) >= 0).findFirst()
            .orElse(null);
    }

    /**
     * @return the verdicts of the requester in the view, after settling all the entities
     */
    private static byte[] settleAll(RightsView view)
    {
        byte[] verdicts = view.getVerdicts(REQUESTER);
        for (int entity = 0; entity < verdicts.length; entity++) {
            if (verdicts[entity] == RightsView.UNKNOWN) {
                view.settle(REQUESTER, verdicts, entity);
            }
        }
        return verdicts;
    }

    @Test
    void entitiesOfEscapedKeys() throws IOException
    {
        index("1", "xwiki:A.B.Page");
        // Page in the space "A.B".
        index("2", "xwiki:A\\.B.Page");
        index("3", "xwiki:A.Page");
        // Page in the space "A\".
        index("4", "xwiki:A\\\\.Page");
        index("5", "xwiki:AB.Page");
        // The document B of the space A, which declares rules.
        index("6", "xwiki:A.B", allowView("xwiki:A.B", GROUP));
        index("7", "sub:A.B.C.Page");
        index("8", "xwiki:A.WebPreferences", allowView(SPACE_A, GROUP));
        index("9", "xwiki:A.B.WebPreferences", allowView(SPACE_A_B, GROUP));
        index("10", "xwiki:A\\.B.WebPreferences", allowView("xwiki:A\\.B.", GROUP));
        index("11", "sub:A.B.WebPreferences", allowView("sub:A.B.", GROUP));

        RightsView view = reopen();

        assertEquals(SPACE_A_B, getEntityKey(view, "xwiki:A.B.Page"));
        assertEquals("xwiki:A\\.B.", getEntityKey(view, "xwiki:A\\.B.Page"));
        assertEquals(SPACE_A, getEntityKey(view, "xwiki:A.Page"));
        assertEquals(MAIN_WIKI, getEntityKey(view, "xwiki:A\\\\.Page"));
        assertEquals(MAIN_WIKI, getEntityKey(view, "xwiki:AB.Page"));
        assertEquals("xwiki:A.B", getEntityKey(view, "xwiki:A.B"));
        assertEquals("sub:A.B.", getEntityKey(view, "sub:A.B.C.Page"));
        for (String docRef : List.of("xwiki:A.B.Page", "xwiki:A\\.B.Page", "xwiki:A.Page", "xwiki:A\\\\.Page",
            "xwiki:AB.Page", "xwiki:A.B", "sub:A.B.C.Page", "xwiki:A.WebPreferences"))
        {
            assertEquals(getExpectedEntityKey(view, docRef), getEntityKey(view, docRef), docRef);
        }

        RightsEntity spaceAB = view.getEntities().get(view.getEntityIndex(SPACE_A_B));
        assertEquals(SPACE_A, view.getEntities().get(spaceAB.getParent()).getKey());
    }

    @Test
    void reuseAcrossSearchers() throws IOException
    {
        index("home", MAIN_HOME);
        index("secret", SECRET, allowView(SECRET, GROUP));
        RightsView first = reopen();
        int secret = first.getEntityIndex(SECRET);

        // A content change keeps the entities and the verdicts, and the array of the unchanged segment.
        index("other", "xwiki:Main.Other");
        RightsView contentChange = reopen();
        assertSame(first.getEntities(), contentChange.getEntities());
        assertSame(first.getGeneration(), contentChange.getGeneration());
        assertSame(first.getOrdToEntity(0), contentChange.getOrdToEntity(0));

        // Re-indexing a document with the same rules too.
        index("secret", SECRET, allowView(SECRET, GROUP));
        RightsView sameRules = reopen();
        assertSame(first.getEntities(), sameRules.getEntities());
        assertSame(first.getGeneration(), sameRules.getGeneration());
        assertEquals(SECRET, getEntityKey(sameRules, SECRET));

        // A new space entity is appended and patched into the existing segments, without changing the previous
        // views.
        index("preferences", MAIN_PREFERENCES, allowView(MAIN_SPACE, GROUP));
        RightsView newSpace = reopen();
        assertEquals(secret, newSpace.getEntityIndex(SECRET));
        assertEquals(MAIN_SPACE, getEntityKey(newSpace, MAIN_HOME));
        assertEquals(SECRET, getEntityKey(newSpace, SECRET));
        assertEquals(MAIN_SPACE,
            newSpace.getEntities().get(newSpace.getEntities().get(secret).getParent()).getKey());
        assertNotSame(first.getGeneration(), newSpace.getGeneration());
        assertEquals(MAIN_WIKI, getEntityKey(first, MAIN_HOME));

        // A rule change keeps the indexes, in a new generation.
        index("secret", SECRET, allowView(SECRET, OTHER_GROUP));
        RightsView ruleChange = reopen();
        assertEquals(secret, ruleChange.getEntityIndex(SECRET));
        assertNotSame(newSpace.getGeneration(), ruleChange.getGeneration());

        // Removing the rules keeps the entity, without rules.
        index("secret", SECRET);
        RightsView removed = reopen();
        assertEquals(secret, removed.getEntityIndex(SECRET));
        assertTrue(removed.getEntities().get(secret).getRules().isEmpty());
        assertEquals(SECRET, getEntityKey(removed, SECRET));

        // Merging the segments changes nothing to the entities.
        this.writer.getConfig().setMergePolicy(new TieredMergePolicy());
        this.writer.forceMerge(1);
        RightsView merged = reopen();
        assertSame(removed.getEntities(), merged.getEntities());
        assertSame(removed.getGeneration(), merged.getGeneration());
        assertEquals(MAIN_SPACE, getEntityKey(merged, MAIN_HOME));
    }

    @Test
    void compactsEntitiesWithoutRules() throws IOException
    {
        int count = 1500;
        for (int i = 0; i < count; i++) {
            String docRef = "xwiki:Main.Page" + i;
            index(String.valueOf(i), docRef, allowView(docRef, GROUP));
        }
        RightsView view = reopen();
        settleAll(view);
        // The pages and the main wiki.
        assertEquals(count + 1, view.getEntities().size());

        for (int i = 0; i < count; i++) {
            index(String.valueOf(i), "xwiki:Main.Page" + i);
        }
        index("kept", SECRET, allowView(SECRET, GROUP));
        RightsView compacted = reopen();

        assertEquals(2, compacted.getEntities().size());
        // The entities are numbered again, so their verdicts are computed again.
        assertArrayEquals(new byte[2], compacted.getVerdicts(REQUESTER));
        assertEquals(SECRET, getEntityKey(compacted, SECRET));
        assertEquals(MAIN_WIKI, getEntityKey(compacted, "xwiki:Main.Page0"));
    }

    @Test
    void invalidRuleHidesItsDocument() throws IOException
    {
        index("home", MAIN_HOME, "invalid");
        RightsView view = reopen();

        assertTrue(view.getEntities().get(view.getEntityIndex(MAIN_HOME)).isOpaque());
    }

    @Test
    void verdictsFollowTheChangedEntities() throws IOException
    {
        index("home", MAIN_HOME);
        index("secret", SECRET, allowView(SECRET, GROUP));
        index("other", OTHER_PAGE, allowView(OTHER_PAGE, GROUP));
        RightsView first = reopen();
        int secret = first.getEntityIndex(SECRET);
        int other = first.getEntityIndex(OTHER_PAGE);
        int mainWiki = first.getEntityIndex(MAIN_WIKI);
        byte[] firstVerdicts = settleAll(first);
        assertEquals(RightsView.ALLOW, firstVerdicts[secret]);

        // Commits that don't change any rule keep the verdicts.
        index("home", MAIN_HOME);
        assertSame(firstVerdicts, reopen().getVerdicts(REQUESTER));

        // A changed document: only its verdict is computed again.
        index("secret", SECRET, allowView(SECRET, OTHER_GROUP));
        RightsView changed = reopen();
        byte[] changedVerdicts = changed.getVerdicts(REQUESTER);
        assertNotSame(firstVerdicts, changedVerdicts);
        assertEquals(RightsView.UNKNOWN, changedVerdicts[secret]);
        assertEquals(RightsView.ALLOW, changedVerdicts[other]);
        assertEquals(RightsView.ALLOW, changedVerdicts[mainWiki]);
        assertEquals(RightsView.DENY, changed.settle(REQUESTER, changedVerdicts, secret));
        // The searcher of the previous generation, still open, keeps its own verdicts.
        assertSame(firstVerdicts, first.getVerdicts(REQUESTER));
        assertEquals(RightsView.ALLOW, firstVerdicts[secret]);

        // A new space: the verdicts of the entities below it are computed again.
        settleAll(changed);
        index("preferences", MAIN_PREFERENCES, allowView(MAIN_SPACE, GROUP));
        RightsView newSpace = reopen();
        byte[] newSpaceVerdicts = newSpace.getVerdicts(REQUESTER);
        assertEquals(changed.getEntities().size() + 1, newSpaceVerdicts.length);
        assertEquals(RightsView.UNKNOWN, newSpaceVerdicts[secret]);
        assertEquals(RightsView.UNKNOWN, newSpaceVerdicts[newSpace.getEntityIndex(MAIN_SPACE)]);
        assertEquals(RightsView.ALLOW, newSpaceVerdicts[other]);
        assertEquals(RightsView.ALLOW, newSpaceVerdicts[mainWiki]);
        // Only the verdicts of the last two generations are kept.
        byte[] recomputed = first.getVerdicts(REQUESTER);
        assertNotSame(firstVerdicts, recomputed);
        assertArrayEquals(new byte[first.getEntities().size()], recomputed);

        // The rules of the main wiki apply everywhere.
        settleAll(newSpace);
        index("wiki", "xwiki:XWiki.XWikiPreferences", allowView(MAIN_WIKI, GROUP));
        RightsView mainWikiChange = reopen();
        assertArrayEquals(new byte[mainWikiChange.getEntities().size()], mainWikiChange.getVerdicts(REQUESTER));
    }

    @Test
    void mergedSegmentsKeepTheGeneration() throws IOException
    {
        index("secret", SECRET, allowView(SECRET, GROUP));
        reopen();
        index("other", OTHER_PAGE, allowView(OTHER_PAGE, GROUP));
        RightsView beforeMerge = reopen();
        assertEquals(2, this.reader.leaves().size());

        this.writer.getConfig().setMergePolicy(new TieredMergePolicy());
        this.writer.forceMerge(1);
        RightsView merged = reopen();
        assertEquals(1, this.reader.leaves().size());
        assertSame(beforeMerge.getGeneration(), merged.getGeneration());

        // The rules of the merged segment are still known when the rows of the old segments are gone.
        index("secret", SECRET);
        RightsView removed = reopen();
        assertTrue(removed.getEntities().get(removed.getEntityIndex(SECRET)).getRules().isEmpty());
        assertEquals(1, removed.getEntities().get(removed.getEntityIndex(OTHER_PAGE)).getRules().size());
    }

    @Test
    void sameRulesInManyRowsAreSharedAndCounted() throws IOException
    {
        String rule = allowView(SECRET, GROUP);
        index("1", SECRET, rule);
        index("2", SECRET, rule);
        RightsView view = reopen();
        RightsEntity entity = view.getEntities().get(view.getEntityIndex(SECRET));
        assertEquals(1, entity.getRules().size());

        // The rule stays as long as one row holds it.
        index("1", SECRET);
        assertSame(view.getGeneration(), reopen().getGeneration());
        index("2", SECRET);
        RightsView removed = reopen();
        assertTrue(removed.getEntities().get(removed.getEntityIndex(SECRET)).getRules().isEmpty());
    }
}

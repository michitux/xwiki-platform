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
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsTableCodec;
import org.xwiki.search.solr.internal.rightsfilter.contract.RuleToken;
import org.xwiki.search.solr.internal.rightsfilter.contract.ViewRights;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SimplePortableSecurityRule;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    /** A page whose key starts with the key of the Main space without being below it. */
    private static final String MAIN_SIBLING = "xwiki:MainOther.Page";

    private static final RightsRequester REQUESTER =
        new RightsRequester(new RightsClause(TestKeys.key("xwiki:XWiki.User"), List.of(TestKeys.key(GROUP)),
            RightsTableCodec.encode(ViewRights.select(List.of(Right.VIEW))), RightsFilterContract.SETTLEMENT_DEFAULT),
            EntityKeys::getDocumentReference);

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

    private static String allowView(String key, String group)
    {
        return RuleToken.acl(TestKeys.key(key), 0, new SimplePortableSecurityRule(RuleState.ALLOW, List.of("view"),
            List.of(), List.of(TestKeys.document(group)))).encode();
    }

    /**
     * Index (or re-index) a row of a document.
     */
    private void index(String id, String docRef, String... rules) throws IOException
    {
        Document document = new Document();
        document.add(new StringField(ID, id, Field.Store.NO));
        document.add(new SortedDocValuesField(RightsViewBuilder.DOCREF_FIELD, new BytesRef(TestKeys.key(docRef))));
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
            int ord = docRefs.lookupTerm(new BytesRef(TestKeys.key(docRef)));
            if (ord >= 0) {
                int entity = view.getOrdToEntity(leaf.ord)[ord];
                keys.add(entity < 0 ? null : TestKeys.name(view.getEntities().get(entity).getKey()));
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
        if (indexOf(view, docRef) >= 0) {
            return docRef;
        }
        return EntityKeys.getAncestorKeys(TestKeys.key(docRef)).stream().map(TestKeys::name)
            .filter(name -> indexOf(view, name) >= 0).findFirst().orElse(null);
    }

    private static int indexOf(RightsView view, String key)
    {
        List<RightsEntity> entities = view.getEntities();
        for (int index = 0; index < entities.size(); index++) {
            if (entities.get(index).getKey().equals(TestKeys.key(key))) {
                return index;
            }
        }
        return -1;
    }

    /**
     * @return the verdicts of the requester in the view, after settling all the entities
     */
    private static int[] settleAll(RightsView view)
    {
        RightsView.Requester requester = view.forRequester(REQUESTER);
        for (int entity = 0; entity < view.getEntities().size(); entity++) {
            requester.isVisible(entity);
        }
        return view.getVerdicts(REQUESTER);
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

        RightsEntity spaceAB = view.getEntities().get(indexOf(view, SPACE_A_B));
        assertEquals(SPACE_A, TestKeys.name(view.getEntities().get(spaceAB.getParent()).getKey()));
    }

    @Test
    void segmentsNotMatchingTheViewAreHidden() throws IOException
    {
        index("home", MAIN_HOME);
        RightsView view = reopen();
        LeafReaderContext leaf = this.reader.leaves().get(0);
        SortedDocValues docRefs = DocValues.getSorted(leaf.reader(), RightsViewBuilder.DOCREF_FIELD);
        int home = docRefs.lookupTerm(new BytesRef(TestKeys.key(MAIN_HOME)));
        RightsView.Requester requester = view.forRequester(REQUESTER);

        assertTrue(requester.segment(leaf.ord, docRefs.getValueCount()).isVisible(home));
        assertFalse(requester.segment(leaf.ord, docRefs.getValueCount() + 1).isVisible(home));
        assertFalse(requester.segment(this.reader.leaves().size(), docRefs.getValueCount()).isVisible(home));
    }

    @Test
    void reuseAcrossSearchers() throws IOException
    {
        index("home", MAIN_HOME);
        index("secret", SECRET, allowView(SECRET, GROUP));
        RightsView first = reopen();
        int secret = indexOf(first, SECRET);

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
        assertEquals(secret, indexOf(newSpace, SECRET));
        assertEquals(MAIN_SPACE, getEntityKey(newSpace, MAIN_HOME));
        assertEquals(SECRET, getEntityKey(newSpace, SECRET));
        assertEquals(MAIN_SPACE,
            TestKeys.name(newSpace.getEntities().get(newSpace.getEntities().get(secret).getParent()).getKey()));
        assertNotSame(first.getGeneration(), newSpace.getGeneration());
        assertEquals(MAIN_WIKI, getEntityKey(first, MAIN_HOME));

        // A rule change keeps the indexes, in a new generation.
        index("secret", SECRET, allowView(SECRET, OTHER_GROUP));
        RightsView ruleChange = reopen();
        assertEquals(secret, indexOf(ruleChange, SECRET));
        assertNotSame(newSpace.getGeneration(), ruleChange.getGeneration());

        // Removing the rules keeps the entity, without rules.
        index("secret", SECRET);
        RightsView removed = reopen();
        assertEquals(secret, indexOf(removed, SECRET));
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
        assertArrayEquals(VerdictArrays.create(2), compacted.getVerdicts(REQUESTER));
        assertEquals(SECRET, getEntityKey(compacted, SECRET));
        assertEquals(MAIN_WIKI, getEntityKey(compacted, "xwiki:Main.Page0"));
    }

    @Test
    void invalidRuleHidesItsDocument() throws IOException
    {
        index("home", MAIN_HOME, "invalid");
        RightsView view = reopen();

        assertTrue(view.getEntities().get(indexOf(view, MAIN_HOME)).isOpaque());
    }

    @Test
    void verdictsFollowTheChangedEntities() throws IOException
    {
        index("home", MAIN_HOME);
        index("secret", SECRET, allowView(SECRET, GROUP));
        index("other", OTHER_PAGE, allowView(OTHER_PAGE, GROUP));
        index("sibling", MAIN_SIBLING, allowView(MAIN_SIBLING, GROUP));
        RightsView first = reopen();
        int secret = indexOf(first, SECRET);
        int other = indexOf(first, OTHER_PAGE);
        int mainWiki = indexOf(first, MAIN_WIKI);
        int[] firstVerdicts = settleAll(first);
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(firstVerdicts, secret));

        // Commits that don't change any rule keep the verdicts.
        index("home", MAIN_HOME);
        assertSame(firstVerdicts, reopen().getVerdicts(REQUESTER));

        // A changed document: only its verdict is computed again.
        index("secret", SECRET, allowView(SECRET, OTHER_GROUP));
        RightsView changed = reopen();
        int[] changedVerdicts = changed.getVerdicts(REQUESTER);
        assertNotSame(firstVerdicts, changedVerdicts);
        assertEquals(VerdictArrays.UNKNOWN, VerdictArrays.get(changedVerdicts, secret));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(changedVerdicts, other));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(changedVerdicts, mainWiki));
        assertFalse(changed.forRequester(REQUESTER).isVisible(secret));
        assertEquals(VerdictArrays.DENY, VerdictArrays.get(changedVerdicts, secret));
        // The searcher of the previous generation, still open, keeps its own verdicts.
        assertSame(firstVerdicts, first.getVerdicts(REQUESTER));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(firstVerdicts, secret));

        // A new space: the verdicts of the entities below it are computed again.
        settleAll(changed);
        index("preferences", MAIN_PREFERENCES, allowView(MAIN_SPACE, GROUP));
        RightsView newSpace = reopen();
        int[] newSpaceVerdicts = newSpace.getVerdicts(REQUESTER);
        assertEquals(changed.getEntities().size() + 1, newSpace.getEntities().size());
        assertEquals(VerdictArrays.UNKNOWN, VerdictArrays.get(newSpaceVerdicts, secret));
        assertEquals(VerdictArrays.UNKNOWN, VerdictArrays.get(newSpaceVerdicts, indexOf(newSpace, MAIN_SPACE)));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(newSpaceVerdicts, other));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(newSpaceVerdicts, indexOf(newSpace, MAIN_SIBLING)));
        assertEquals(VerdictArrays.ALLOW, VerdictArrays.get(newSpaceVerdicts, mainWiki));
        // Only the verdicts of the last two generations are kept.
        int[] recomputed = first.getVerdicts(REQUESTER);
        assertNotSame(firstVerdicts, recomputed);
        assertArrayEquals(VerdictArrays.create(first.getEntities().size()), recomputed);

        // The rules of the main wiki apply everywhere, including the other wikis.
        index("sub", "sub:Main.Page", allowView("sub:Main.Page", GROUP));
        settleAll(reopen());
        index("wiki", "xwiki:XWiki.XWikiPreferences", allowView(MAIN_WIKI, GROUP));
        RightsView mainWikiChange = reopen();
        assertArrayEquals(VerdictArrays.create(mainWikiChange.getEntities().size()),
            mainWikiChange.getVerdicts(REQUESTER));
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
        assertTrue(removed.getEntities().get(indexOf(removed, SECRET)).getRules().isEmpty());
        assertEquals(1, removed.getEntities().get(indexOf(removed, OTHER_PAGE)).getRules().size());
    }

    @Test
    void sameRulesInManyRowsAreSharedAndCounted() throws IOException
    {
        String rule = allowView(SECRET, GROUP);
        index("1", SECRET, rule);
        index("2", SECRET, rule);
        RightsView view = reopen();
        RightsEntity entity = view.getEntities().get(indexOf(view, SECRET));
        assertEquals(1, entity.getRules().size());

        // The rule stays as long as one row holds it.
        index("1", SECRET);
        assertSame(view.getGeneration(), reopen().getGeneration());
        index("2", SECRET);
        RightsView removed = reopen();
        assertTrue(removed.getEntities().get(indexOf(removed, SECRET)).getRules().isEmpty());
    }

    @Test
    void incrementalEntitiesMatchAFreshBuild() throws IOException
    {
        List<String> docRefs = new ArrayList<>(List.of("xwiki:A.B.Page", "xwiki:A\\.B.Page", "xwiki:A.Page",
            "xwiki:A\\\\.Page", "xwiki:AB.Page", "xwiki:A.B.C.Page", "sub:A.B.C.Page"));
        for (int i = 0; i < docRefs.size(); i++) {
            index("page" + i, docRefs.get(i));
        }
        reopen();

        // Entities added one commit at a time, the spaces after the entities below them.
        List<List<String>> additions = List.of(List.of("xwiki:A.B.C.Page", "xwiki:A.B.C.Page"),
            List.of("xwiki:A.B", "xwiki:A.B"), List.of("xwiki:A.B.WebPreferences", SPACE_A_B),
            List.of("xwiki:A\\.B.WebPreferences", "xwiki:A\\.B."), List.of("xwiki:A.WebPreferences", SPACE_A),
            List.of("sub:A.B.WebPreferences", "sub:A.B."), List.of("xwiki:A.B.C.WebPreferences", "xwiki:A.B.C."));
        for (int i = 0; i < additions.size(); i++) {
            List<String> addition = additions.get(i);
            index("rules" + i, addition.get(0), allowView(addition.get(1), GROUP));
            docRefs.add(addition.get(0));
            RightsView incremental = reopen();
            RightsView fresh = new RightsViewBuilder().build(this.reader);

            for (String docRef : docRefs) {
                assertEquals(getEntityKey(fresh, docRef), getEntityKey(incremental, docRef), docRef);
            }
            for (RightsEntity entity : fresh.getEntities()) {
                RightsEntity incrementalEntity = incremental.getEntities().get(indexOf(incremental, TestKeys.name(entity.getKey())));
                assertEquals(getParentKey(fresh, entity), getParentKey(incremental, incrementalEntity),
                    entity.getKey());
            }
            assertEquals(fresh.getEntities().size(), incremental.getEntities().size());
        }
    }

    private static String getParentKey(RightsView view, RightsEntity entity)
    {
        return entity.getParent() >= 0 ? view.getEntities().get(entity.getParent()).getKey() : null;
    }
}

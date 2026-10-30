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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.SortedDocValuesField;
import org.apache.lucene.document.SortedSetDocValuesField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.BytesRef;
import org.xwiki.security.settlement.internal.AccessState;
import org.xwiki.security.settlement.internal.LevelType;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.RuleToken;

/**
 * Generates the synthetic index of {@link RightsFilterBenchmark}: a Lucene index with the layout of the search core
 * for the fields the rights filter reads ({@code docref} and {@code acl_rules}), plus a facet field and a field to
 * select a fraction of the rows.
 * <p>
 * The content mimics a large farm: documents spread over nested spaces of several wikis, each with a variable number
 * of rows (the document, its objects, attachments...), user profiles granting edit to their user (which implies view,
 * so that each profile is an entity), restricted spaces and documents naming groups with a skewed popularity, private
 * sub-wikis, and a share of documents re-indexed after the initial indexing so that they appear in several segments.
 *
 * @version $Id$
 */
final class BenchmarkIndex
{
    static final String DOC_FIELD = "doc";

    static final String SPACE_FIELD = "space";

    static final String BUCKET_FIELD = "bucket";

    static final int BUCKETS = 100;

    static final String MAIN_WIKI = "xwiki:";

    static final String ALL_GROUP = "xwiki:XWiki.XWikiAllGroup";

    static final String ADMIN_GROUP = "xwiki:XWiki.XWikiAdminGroup";

    private static final String VIEW = "view";

    private static final String EDIT = "edit";

    private static final String ADMIN = "admin";

    private static final String MARKER = "benchmark.properties";

    private static final String XWIKI_SPACE = "XWiki.";

    private static final int TOP_SPACES = 50;

    private final BenchmarkParameters parameters;

    private final Random random;

    BenchmarkIndex(BenchmarkParameters parameters)
    {
        this.parameters = parameters;
        this.random = new Random(parameters.seed);
    }

    /**
     * @return the rights of XWiki, with the same properties as the registered rights
     */
    static RightTable createRights()
    {
        EnumSet<LevelType> all = EnumSet.allOf(LevelType.class);
        EnumSet<LevelType> wikiOnly = EnumSet.of(LevelType.MAIN_WIKI, LevelType.WIKI);
        EnumSet<LevelType> farmOnly = EnumSet.of(LevelType.MAIN_WIKI);
        RightTable.Builder builder = new RightTable.Builder();
        int login = builder.add("login", AccessState.ALLOW, AccessState.ALLOW, true, wikiOnly);
        int view = builder.add(VIEW, AccessState.ALLOW, AccessState.DENY, true, all);
        int edit = builder.add(EDIT, AccessState.ALLOW, AccessState.DENY, true, all);
        int delete = builder.add("delete", AccessState.DENY, AccessState.DENY, true, all);
        int creator =
            builder.add("creator", AccessState.DENY, AccessState.ALLOW, false, EnumSet.of(LevelType.DOCUMENT));
        int register = builder.add("register", AccessState.ALLOW, AccessState.ALLOW, true, wikiOnly);
        int comment = builder.add("comment", AccessState.ALLOW, AccessState.DENY, true, all);
        int script = builder.add("script", AccessState.DENY, AccessState.DENY, true, all);
        int admin = builder.add(ADMIN, AccessState.DENY, AccessState.ALLOW, false,
            EnumSet.of(LevelType.MAIN_WIKI, LevelType.WIKI, LevelType.SPACE));
        int createWiki = builder.add("createwiki", AccessState.DENY, AccessState.DENY, true, farmOnly);
        int programming = builder.add("programming", AccessState.DENY, AccessState.ALLOW, false, farmOnly);
        builder.setImpliedRights(edit, 1L << view);
        builder.setImpliedRights(delete, 1L << view);
        builder.setImpliedRights(creator, 1L << delete);
        long adminImplied = (1L << login) | (1L << view) | (1L << script) | (1L << edit) | (1L << delete)
            | (1L << register) | (1L << comment);
        builder.setImpliedRights(admin, adminImplied);
        builder.setImpliedRights(programming, adminImplied | (1L << admin) | (1L << createWiki));
        return builder.build();
    }

    /**
     * Generate the index in the directory, unless it already holds the index of the same parameters.
     *
     * @param parameters the parameters of the benchmark
     * @return {@code true} if the index was generated, {@code false} if the existing one was reused
     * @throws IOException if the index can't be written
     */
    static boolean prepare(BenchmarkParameters parameters) throws IOException
    {
        Path marker = parameters.directory.resolve(MARKER);
        String description = parameters.describeIndex();
        if (Files.exists(marker) && description.equals(Files.readString(marker, StandardCharsets.UTF_8))) {
            return false;
        }

        Files.createDirectories(parameters.directory);
        Files.deleteIfExists(marker);
        new BenchmarkIndex(parameters).generate();
        Files.writeString(marker, description, StandardCharsets.UTF_8);

        return true;
    }

    static String wikiKey(int wiki)
    {
        return wiki == 0 ? MAIN_WIKI : "wiki" + wiki + ':';
    }

    static String userKey(int user)
    {
        return MAIN_WIKI + XWIKI_SPACE + "User" + user;
    }

    static String groupKey(int group)
    {
        return MAIN_WIKI + XWIKI_SPACE + "Group" + group;
    }

    String spaceKey(int space)
    {
        int wiki = space % this.parameters.wikis;
        int local = space / this.parameters.wikis;
        StringBuilder key = new StringBuilder(wikiKey(wiki));
        key.append("Top").append(local % TOP_SPACES).append('.');
        int depth = 1 + local % 3;
        if (depth > 1) {
            key.append("Sub").append(local).append('.');
        }
        if (depth > 2) {
            key.append("Leaf").append(local).append('.');
        }
        return key.toString();
    }

    String documentKey(int document)
    {
        if (document < this.parameters.users) {
            return userKey(document);
        }

        int space = (int) Math.floorMod(document * 2654435761L, (long) this.parameters.spaces);
        return spaceKey(space) + "Page" + document;
    }

    /**
     * Receives the documents of the synthetic farm.
     */
    @FunctionalInterface
    interface DocumentSink
    {
        /**
         * @param key the key of the document
         * @param rules the encoded rules declared by the document
         * @param rowCount the number of rows of the document
         * @throws IOException if the document can't be written
         */
        void add(String key, List<String> rules, int rowCount) throws IOException;
    }

    /**
     * Generate the documents of the farm, as indexed initially: the pages and user profiles, then the preferences of
     * the wikis and of the restricted spaces.
     *
     * @param sink receives the documents
     * @return the indexes of the restricted documents, to re-index them with their rules
     * @throws IOException if a document can't be written
     */
    Set<Integer> generateDocuments(DocumentSink sink) throws IOException
    {
        // Choose the restricted documents and spaces first, so that the documents carry their rules when written.
        Set<Integer> restrictedDocuments = new HashSet<>();
        while (restrictedDocuments.size() < this.parameters.restrictedDocuments) {
            restrictedDocuments.add(this.parameters.users
                + this.random.nextInt(this.parameters.documents - this.parameters.users));
        }
        Map<String, List<String>> preferences = new LinkedHashMap<>();
        for (int wiki = 0; wiki < this.parameters.wikis; wiki++) {
            String key = wikiKey(wiki);
            preferences.put(key + XWIKI_SPACE + "XWikiPreferences", wikiRules(wiki, key));
        }
        Set<String> restrictedSpaces = new HashSet<>();
        int attempts = 0;
        while (restrictedSpaces.size() < this.parameters.restrictedSpaces && attempts++ < 10 * this.parameters.spaces) {
            String key = spaceKey(this.random.nextInt(this.parameters.spaces));
            if (restrictedSpaces.add(key)) {
                preferences.put(key + "WebPreferences", spaceRules(key));
            }
        }

        for (int document = 0; document < this.parameters.documents; document++) {
            String key = documentKey(document);
            List<String> rules = List.of();
            if (document < this.parameters.users) {
                rules = profileRules(key);
            } else if (restrictedDocuments.contains(document)) {
                rules = documentRules(key);
            }
            sink.add(key, rules, rowCount());
        }
        for (Map.Entry<String, List<String>> entry : preferences.entrySet()) {
            sink.add(entry.getKey(), entry.getValue(), 1);
        }

        return restrictedDocuments;
    }

    /**
     * @param restrictedDocuments the restricted documents
     * @return a random page (not a user profile), with its rules
     */
    Map.Entry<String, List<String>> randomUpdate(Set<Integer> restrictedDocuments)
    {
        int document = this.parameters.users + this.random.nextInt(this.parameters.documents - this.parameters.users);
        String key = documentKey(document);
        return Map.entry(key, restrictedDocuments.contains(document) ? documentRules(key) : List.of());
    }

    private void generate() throws IOException
    {
        IndexWriterConfig config = new IndexWriterConfig();
        config.setOpenMode(IndexWriterConfig.OpenMode.CREATE);
        config.setRAMBufferSizeMB(this.parameters.ramBufferMB);
        try (Directory directory = FSDirectory.open(this.parameters.directory);
            IndexWriter writer = new IndexWriter(directory, config))
        {
            Set<Integer> restrictedDocuments =
                generateDocuments((key, rules, rowCount) -> writer.addDocuments(rows(key, rules, rowCount)));
            writer.commit();

            // Re-index some documents, as edits do, so that their rows move to new segments and leave deleted rows
            // behind.
            for (int i = 0; i < this.parameters.updates; i++) {
                Map.Entry<String, List<String>> update = randomUpdate(restrictedDocuments);
                writer.updateDocuments(new Term(DOC_FIELD, update.getKey()),
                    rows(update.getKey(), update.getValue(), rowCount()));
                // Commit regularly as Solr does, which creates the small segments of a live index.
                if (i % this.parameters.commitEvery == 0) {
                    writer.commit();
                }
            }
            writer.commit();
        }
    }

    int rowCount()
    {
        return 1 + this.random.nextInt(2 * this.parameters.rowsPerDocument - 1);
    }

    List<Document> rows(String key, List<String> rules, int count)
    {
        BytesRef docRef = new BytesRef(key);
        BytesRef space = new BytesRef(key.substring(0, key.lastIndexOf('.')));
        List<Document> documents = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Document document = new Document();
            document.add(new StringField(DOC_FIELD, key, Field.Store.NO));
            document.add(new SortedDocValuesField(RightsViewBuilder.DOCREF_FIELD, docRef));
            document.add(new SortedDocValuesField(SPACE_FIELD, space));
            document.add(new StringField(BUCKET_FIELD, "b" + this.random.nextInt(BUCKETS), Field.Store.NO));
            if (i == 0) {
                for (String rule : rules) {
                    document.add(new SortedSetDocValuesField(RightsViewBuilder.RULES_FIELD, new BytesRef(rule)));
                }
            }
            documents.add(document);
        }
        return documents;
    }

    /**
     * @param key the key of a user profile
     * @return the rules of the profile, granting edit to its user
     */
    static List<String> profileRules(String key)
    {
        return List.of(rule(key, 0, AccessState.ALLOW, List.of(EDIT), List.of(key), List.of()));
    }

    /**
     * @param key the key of a space
     * @param group the group allowed to view the space
     * @return the rules restricting the space to the group
     */
    static List<String> restrictedSpaceRules(String key, String group)
    {
        return List.of(rule(key, 0, AccessState.ALLOW, List.of(VIEW), List.of(), List.of(group)));
    }

    /**
     * @return a group index, the groups with a low index being much more frequent
     */
    private String randomGroup()
    {
        double r = this.random.nextDouble();
        return groupKey((int) (this.parameters.groups * r * r));
    }

    private String randomUser()
    {
        return userKey(this.random.nextInt(Math.max(1, this.parameters.users)));
    }

    private List<String> wikiRules(int wiki, String key)
    {
        List<String> rules = new ArrayList<>();
        rules.add(rule(key, 0, AccessState.ALLOW, List.of(ADMIN), List.of(), List.of(ADMIN_GROUP)));
        if (wiki % 2 == 1) {
            // A private wiki.
            rules.add(rule(key, 1, AccessState.ALLOW, List.of(VIEW), List.of(), List.of(groupKey(wiki))));
        }
        return rules;
    }

    private List<String> spaceRules(String key)
    {
        List<String> rules = new ArrayList<>();
        int kind = this.random.nextInt(10);
        if (kind < 6) {
            List<String> groups = new ArrayList<>(List.of(randomGroup()));
            if (this.random.nextBoolean()) {
                groups.add(randomGroup());
            }
            List<String> users = this.random.nextInt(10) < 3 ? List.of(randomUser()) : List.of();
            rules.add(rule(key, 0, AccessState.ALLOW, List.of(VIEW), users, groups));
        } else if (kind < 8) {
            // Hidden from guests only.
            rules.add(rule(key, 0, AccessState.ALLOW, List.of(VIEW, EDIT), List.of(), List.of(ALL_GROUP)));
        } else {
            rules.add(rule(key, 0, AccessState.DENY, List.of(VIEW), List.of(), List.of(randomGroup())));
        }
        if (this.random.nextBoolean()) {
            rules.add(rule(key, 1, AccessState.ALLOW, List.of(ADMIN), List.of(), List.of(randomGroup())));
        }
        return rules;
    }

    private List<String> documentRules(String key)
    {
        if (this.random.nextBoolean()) {
            return List.of(
                rule(key, 0, AccessState.ALLOW, List.of(VIEW), List.of(randomUser()), List.of(randomGroup())));
        }
        return List.of(rule(key, 0, AccessState.DENY, List.of(VIEW), List.of(randomUser()), List.of()));
    }

    static String rule(String key, int sequence, AccessState state, List<String> rights, List<String> users,
        List<String> groups)
    {
        return new RuleToken(key, sequence, state, rights, users, groups).encode();
    }
}

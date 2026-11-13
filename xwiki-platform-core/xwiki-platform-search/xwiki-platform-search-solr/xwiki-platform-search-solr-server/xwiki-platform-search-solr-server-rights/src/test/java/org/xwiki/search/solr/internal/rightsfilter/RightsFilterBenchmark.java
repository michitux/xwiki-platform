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
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.SortedDocValues;
import org.apache.lucene.index.SortedSetDocValues;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.TermsEnum;
import org.apache.lucene.search.Collector;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.SimpleCollector;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.util.BytesRef;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.search.QueryParsing;
import org.apache.solr.search.SyntaxError;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;
import org.xwiki.search.solr.internal.rightsfilter.contract.RuleToken;
import org.xwiki.security.authorization.RuleState;

/**
 * Measures the cost of the rights filter on a large synthetic index (see {@link BenchmarkIndex}): the build of the
 * {@link RightsView} of a searcher, which currently happens at every commit, and the cost per candidate row of the
 * {@link RightsCollector} compared to counting and faceting the same rows, for warm and cold verdicts.
 * <p>
 * It runs on a plain Lucene index, without Solr, to isolate the costs of the filter. It's not a test: run its
 * {@link #main(String[])} method with the test classpath, a large heap and the {@code benchmark.*} system properties
 * of {@link BenchmarkParameters}. The generated index is kept in the directory and reused by the next runs with the
 * same parameters. From the module directory, after {@code mvn test-compile}:
 *
 * <pre>
 * mvn dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=target/benchmark.classpath
 * java -Xmx8g -Dbenchmark.scale=large -Dbenchmark.directory=/path/to/index \
 *   -cp target/test-classes:target/classes:$(cat target/benchmark.classpath) \
 *   org.xwiki.search.solr.internal.rightsfilter.RightsFilterBenchmark
 * </pre>
 *
 * @version $Id$
 */
public final class RightsFilterBenchmark
{
    private static final PrintStream OUT = System.out;

    private static final String ROW_FORMAT = "%-28s %10s %12s %12s %12s%n";

    private static final int WARMUPS = 2;

    private static final double NANOS_PER_MILLI = 1_000_000.0;

    private static final String RIGHTS = BenchmarkIndex.RIGHTS;

    /**
     * Prevents the JIT from removing the measured work.
     */
    private static volatile long sink;

    private final BenchmarkParameters parameters;

    private final IndexSearcher searcher;

    private RightsViewBuilder builder;

    private RightsView view;

    private RightsViewBuilder commitBuilder;

    private DirectoryReader commitReader;

    private RightsView commitView;

    private int coldRequesters;

    /**
     * The user for whom queries are filtered.
     */
    private static final class Requester
    {
        private final String name;

        private final String user;

        private final List<String> groups;

        Requester(String name, String user, List<String> groups)
        {
            this.name = name;
            this.user = user;
            this.groups = groups;
        }

        RightsRequester create(String... extraGroups)
        {
            return new RightsRequester(newClause(extraGroups), EntityKeys::getDocumentReference);
        }

        /**
         * @return the local parameters of the filter clause of the requester, as Solr parses them from the query
         */
        SolrParams clause(String... extraGroups)
        {
            try {
                return QueryParsing.getLocalParams(newClause(extraGroups).encode(), new ModifiableSolrParams());
            } catch (SyntaxError e) {
                throw new IllegalStateException(e);
            }
        }

        private RightsClause newClause(String... extraGroups)
        {
            List<String> allGroups = new ArrayList<>(this.groups);
            allGroups.addAll(Arrays.asList(extraGroups));
            String userKey = this.user != null ? TestKeys.key(this.user) : null;
            return new RightsClause(userKey, allGroups.stream().map(TestKeys::key).toList(), RIGHTS,
                RightsFilterContract.SETTLEMENT_DEFAULT);
        }
    }

    /**
     * Counts the collected rows.
     */
    private static class CountCollector extends SimpleCollector
    {
        long count;

        @Override
        public void collect(int doc) throws IOException
        {
            this.count++;
        }

        @Override
        public ScoreMode scoreMode()
        {
            return ScoreMode.COMPLETE_NO_SCORES;
        }
    }

    /**
     * Counts the collected rows per space, as a field facet does.
     */
    private static final class FacetCollector extends CountCollector
    {
        private SortedDocValues spaces;

        private int[] counts;

        @Override
        protected void doSetNextReader(LeafReaderContext context) throws IOException
        {
            this.spaces = DocValues.getSorted(context.reader(), BenchmarkIndex.SPACE_FIELD);
            this.counts = new int[this.spaces.getValueCount()];
        }

        @Override
        public void collect(int doc) throws IOException
        {
            super.collect(doc);
            if (this.spaces.advanceExact(doc)) {
                this.counts[this.spaces.ordValue()]++;
            }
        }
    }

    /**
     * Reads the {@code docref} ordinal of each row, the part of the filter's work that doesn't depend on the rights.
     */
    private static final class DocRefCollector extends CountCollector
    {
        private SortedDocValues docRefs;

        private long ords;

        @Override
        protected void doSetNextReader(LeafReaderContext context) throws IOException
        {
            this.docRefs = DocValues.getSorted(context.reader(), RightsViewBuilder.DOCREF_FIELD);
        }

        @Override
        public void collect(int doc) throws IOException
        {
            super.collect(doc);
            if (this.docRefs.advanceExact(doc)) {
                this.ords += this.docRefs.ordValue();
            }
        }
    }

    private RightsFilterBenchmark(BenchmarkParameters parameters, DirectoryReader reader)
    {
        this.parameters = parameters;
        this.searcher = reader != null ? new IndexSearcher(reader) : null;
        if (this.searcher != null) {
            this.searcher.setQueryCache(null);
        }
    }

    /**
     * @param args ignored, see {@link BenchmarkParameters} for the parameters
     * @throws IOException if the index can't be written or read
     */
    public static void main(String[] args) throws IOException
    {
        BenchmarkParameters parameters = BenchmarkParameters.fromSystemProperties();
        OUT.printf("Index in %s:%n%s", parameters.directory, parameters.describeIndex());
        long start = System.nanoTime();
        if (BenchmarkIndex.prepare(parameters)) {
            OUT.printf("Generated the index in %.1f s%n", (System.nanoTime() - start) / NANOS_PER_MILLI / 1000);
        }

        try (Directory directory = FSDirectory.open(parameters.directory);
            DirectoryReader reader = DirectoryReader.open(directory))
        {
            RightsFilterBenchmark benchmark = new RightsFilterBenchmark(parameters, reader);
            benchmark.describeIndex(reader);
            benchmark.benchmarkBuild(reader);
            benchmark.benchmarkRequesters();
            benchmark.benchmarkQueries();
        }
        new RightsFilterBenchmark(parameters, null).benchmarkCommits();
    }

    private void describeIndex(DirectoryReader reader) throws IOException
    {
        long docRefs = 0;
        long ruleRows = 0;
        long ruleValues = 0;
        for (LeafReaderContext leaf : reader.leaves()) {
            docRefs += DocValues.getSorted(leaf.reader(), RightsViewBuilder.DOCREF_FIELD).getValueCount();
            SortedSetDocValues rules = DocValues.getSortedSet(leaf.reader(), RightsViewBuilder.RULES_FIELD);
            for (int doc = rules.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = rules.nextDoc()) {
                ruleRows++;
                ruleValues += rules.docValueCount();
            }
        }
        OUT.printf("%nIndex: %d segments, %d rows (%d deleted), %d docref values over all segments, "
            + "%d rows with %d rules (deleted included)%n", reader.leaves().size(), reader.numDocs(),
            reader.numDeletedDocs(), docRefs, ruleRows, ruleValues);
    }

    private void benchmarkBuild(DirectoryReader reader) throws IOException
    {
        OUT.printf("%nBuild of the view of a searcher%n");
        long before = usedHeap();
        long[] times = time(() -> {
            this.builder = new RightsViewBuilder();
            this.view = this.builder.build(reader);
            sink += this.view.getEntities().size();
        });
        long after = usedHeap();
        print("first build of the core", times);
        OUT.printf("  %d entities, retained heap of the builder and the view ~%.1f MB, verdicts %d bytes per "
            + "requester%n", this.view.getEntities().size(), (after - before) / NANOS_PER_MILLI,
            VerdictArrays.getSize(VerdictArrays.create(this.view.getEntities().size())));
        print("next build, nothing changed", time(() -> sink += this.builder.build(reader).getEntities().size()));

        // The elementary scans of a first build, to see where its time goes.
        print("scan docref terms", time(() -> {
            for (LeafReaderContext leaf : reader.leaves()) {
                TermsEnum terms = DocValues.getSorted(leaf.reader(), RightsViewBuilder.DOCREF_FIELD).termsEnum();
                for (BytesRef term = terms.next(); term != null; term = terms.next()) {
                    sink += term.length;
                }
            }
        }));
        print("scan and decode the rules", time(() -> {
            for (LeafReaderContext leaf : reader.leaves()) {
                sink += scanRules(leaf.reader());
            }
        }));
    }

    /**
     * A change of the index, as a commit brings.
     */
    @FunctionalInterface
    private interface Change
    {
        void apply(IndexWriter writer) throws IOException;
    }

    /**
     * Measure the build of the views of the searchers following typical commits, on near real-time readers of a writer
     * whose changes are rolled back at the end, so that the generated index stays unchanged.
     */
    private void benchmarkCommits() throws IOException
    {
        OUT.printf("%nBuild of the view after a commit (%d commits per change, each on top of the previous ones)%n",
            this.parameters.iterations);
        OUT.printf("  (kept: the views keeping the generation, and the verdicts of a requester that stay settled; "
            + "update: getting the verdicts of the requester in the new view)%n");
        OUT.printf("  %-36s %10s %10s %9s %11s %10s %10s%n", "", "median ms", "max ms", "segments", "generation",
            "verdicts", "update ms");

        BenchmarkIndex index = new BenchmarkIndex(this.parameters);
        Random random = new Random(this.parameters.seed);
        int[] counter = new int[1];
        IndexWriterConfig config = new IndexWriterConfig();
        config.setRAMBufferSizeMB(this.parameters.ramBufferMB);
        Directory directory = FSDirectory.open(this.parameters.directory);
        IndexWriter writer = new IndexWriter(directory, config);
        try {
            this.commitReader = DirectoryReader.open(writer);
            this.commitBuilder = new RightsViewBuilder();
            this.commitView = this.commitBuilder.build(this.commitReader);

            benchmarkCommit("500 new pages", writer, w -> {
                for (int i = 0; i < 500; i++) {
                    String key = index.spaceKey(random.nextInt(this.parameters.spaces)) + "NewPage" + counter[0]++;
                    w.addDocuments(index.rows(key, List.of(), index.rowCount()));
                }
            });
            benchmarkCommit("100 profiles re-indexed, same rules", writer, w -> {
                for (int i = 0; i < 100; i++) {
                    String key = BenchmarkIndex.userKey(random.nextInt(this.parameters.users));
                    w.updateDocuments(new Term(BenchmarkIndex.DOC_FIELD, key),
                        index.rows(key, BenchmarkIndex.profileRules(key), index.rowCount()));
                }
            });
            benchmarkCommit("1 profile with changed rules", writer, w -> {
                String key = BenchmarkIndex.userKey(random.nextInt(this.parameters.users));
                String rule = BenchmarkIndex.rule(key, 0, RuleState.ALLOW, List.of("edit"), List.of(key),
                    List.of(BenchmarkIndex.groupKey(counter[0]++)));
                w.updateDocuments(new Term(BenchmarkIndex.DOC_FIELD, key),
                    index.rows(key, List.of(rule), index.rowCount()));
            });
            benchmarkCommit("1 new user", writer, w -> {
                String key = BenchmarkIndex.userKey(this.parameters.users + counter[0]++);
                w.addDocuments(index.rows(key, BenchmarkIndex.profileRules(key), index.rowCount()));
            });
            benchmarkCommit("1 space restricted", writer, w -> {
                String key;
                do {
                    key = index.spaceKey(random.nextInt(this.parameters.spaces));
                } while (isEntity(this.commitView, key));
                w.addDocuments(index.rows(key + "WebPreferences",
                    BenchmarkIndex.restrictedSpaceRules(key, BenchmarkIndex.groupKey(0)), 1));
            });

            this.commitReader.close();
        } finally {
            writer.rollback();
            directory.close();
        }
    }

    private void benchmarkCommit(String name, IndexWriter writer, Change change) throws IOException
    {
        long[] times = new long[this.parameters.iterations];
        long[] updates = new long[this.parameters.iterations];
        int kept = 0;
        double keptVerdicts = 0;
        RightsRequester requester = getRequesters().get(1).create();
        for (int i = 0; i < times.length; i++) {
            settleAll(this.commitView, requester);
            change.apply(writer);
            DirectoryReader newReader = DirectoryReader.openIfChanged(this.commitReader, writer);
            this.commitReader.close();
            this.commitReader = newReader;

            long start = System.nanoTime();
            RightsView newView = this.commitBuilder.build(this.commitReader);
            times[i] = System.nanoTime() - start;
            if (newView.getGeneration() == this.commitView.getGeneration()) {
                kept++;
            }
            start = System.nanoTime();
            int[] verdicts = newView.getVerdicts(requester);
            updates[i] = System.nanoTime() - start;
            keptVerdicts += countSettled(verdicts, newView) / (double) newView.getEntities().size();
            this.commitView = newView;
        }
        Arrays.sort(times);
        Arrays.sort(updates);
        OUT.printf("  %-36s %10s %10.1f %9d %11s %9.2f%% %10s%n", name, ms(times),
            times[times.length - 1] / NANOS_PER_MILLI, this.commitReader.leaves().size(), kept + "/" + times.length,
            100 * keptVerdicts / times.length, ms(updates));
    }

    private static boolean isEntity(RightsView view, String key)
    {
        return view.getEntities().stream().anyMatch(entity -> entity.getKey().equals(key));
    }

    private static void settleAll(RightsView view, RightsRequester requester)
    {
        int[] verdicts = view.getVerdicts(requester);
        for (int entity = 0; entity < view.getEntities().size(); entity++) {
            if (VerdictArrays.get(verdicts, entity) == RightsView.UNKNOWN) {
                view.settle(requester, verdicts, entity);
            }
        }
    }

    private static long scanRules(LeafReader reader) throws IOException
    {
        long count = 0;
        SortedSetDocValues rules = DocValues.getSortedSet(reader, RightsViewBuilder.RULES_FIELD);
        for (int doc = rules.nextDoc(); doc != DocIdSetIterator.NO_MORE_DOCS; doc = rules.nextDoc()) {
            for (int i = 0; i < rules.docValueCount(); i++) {
                count += RuleToken.decode(rules.lookupOrd(rules.nextOrd()).utf8ToString()).getSequence() + 1;
            }
        }
        return count;
    }

    private List<Requester> getRequesters()
    {
        List<String> tenGroups = new ArrayList<>(List.of(BenchmarkIndex.ALL_GROUP));
        // Not in the admin group, which would make the user an administrator of the farm.
        List<String> allGroups = new ArrayList<>(List.of(BenchmarkIndex.ALL_GROUP));
        for (int group = 0; group < this.parameters.groups; group++) {
            if (group < 10) {
                tenGroups.add(BenchmarkIndex.groupKey(group));
            }
            allGroups.add(BenchmarkIndex.groupKey(group));
        }

        return List.of(new Requester("guest", null, List.of()),
            new Requester("user, 10 groups", BenchmarkIndex.userKey(1), tenGroups),
            new Requester(String.format("user, %d groups", allGroups.size()), BenchmarkIndex.userKey(2), allGroups),
            // A local user of a public wiki.
            new Requester("local user of wiki2", "wiki2:XWiki.Local", List.of("wiki2:XWiki.XWikiAllGroup")));
    }

    private void benchmarkRequesters()
    {
        OUT.printf("%nParsing of the requester (once per query)%n");
        for (Requester requester : getRequesters()) {
            long[] times = time(() -> {
                for (int i = 0; i < 1000; i++) {
                    sink += requester.create().hashCode();
                }
            });
            OUT.printf("  %-28s %8.1f µs%n", requester.name, median(times) / 1000.0 / 1000);
        }

        benchmarkRequesterCache();

        OUT.printf("%nSettlement of all the entities for a new requester, without query%n");
        for (Requester requester : getRequesters()) {
            long[] times = time(() -> {
                RightsRequester coldRequester = requester.create("xwiki:XWiki.Cold" + this.coldRequesters++);
                settleAll(this.view, coldRequester);
            });
            OUT.printf("  %-28s %8.1f ms %8.2f µs per entity%n", requester.name, median(times) / NANOS_PER_MILLI,
                median(times) / 1000.0 / this.view.getEntities().size());
        }
    }

    /**
     * Measures the parsing of a filter clause by the filter, which decodes the requester of a clause only when it's not
     * in its cache yet: a miss is the first query of a user (or of a new set of groups), a hit any later query.
     */
    private void benchmarkRequesterCache()
    {
        OUT.printf("%nParsing of the filter clause with the requester cache (µs per query)%n");
        OUT.printf("  %-28s %10s %10s%n", "", "miss", "hit");
        DefaultRightsFilter filter = new DefaultRightsFilter(-1);
        for (Requester requester : getRequesters()) {
            long[] misses = time(() -> {
                for (int i = 0; i < 1000; i++) {
                    sink += parse(filter, requester.clause("xwiki:XWiki.Cold" + this.coldRequesters++)).hashCode();
                }
            });
            SolrParams clause = requester.clause();
            parse(filter, clause);
            long[] hits = time(() -> {
                for (int i = 0; i < 1000; i++) {
                    sink += parse(filter, clause).hashCode();
                }
            });
            OUT.printf("  %-28s %10.1f %10.2f%n", requester.name, median(misses) / 1000.0 / 1000,
                median(hits) / 1000.0 / 1000);
        }
        filter.close();
    }

    private static Query parse(DefaultRightsFilter filter, SolrParams clause)
    {
        try {
            return filter.parse(clause);
        } catch (SyntaxError e) {
            throw new IllegalStateException(e);
        }
    }

    private void benchmarkQueries() throws IOException
    {
        List<String> tenBuckets = new ArrayList<>();
        for (int bucket = 0; bucket < 10; bucket++) {
            tenBuckets.add("b" + bucket);
        }
        benchmarkQuery("all rows", new MatchAllDocsQuery());
        benchmarkQuery("10% of the rows", new TermInSetQuery(BenchmarkIndex.BUCKET_FIELD,
            tenBuckets.stream().map(BytesRef::new).toArray(BytesRef[]::new)));
        benchmarkQuery("1% of the rows", new TermQuery(new Term(BenchmarkIndex.BUCKET_FIELD, "b0")));
    }

    private void benchmarkQuery(String name, Query query) throws IOException
    {
        CountCollector counter = new CountCollector();
        this.searcher.search(query, counter);
        long candidates = counter.count;
        OUT.printf("%nQuery on %s: %d candidates (ms: median of %d runs, overhead: ns per candidate over the same "
            + "collector without filter)%n", name, candidates, this.parameters.iterations);
        OUT.printf(ROW_FORMAT, "", "visible", "count ms", "facet ms", "overhead ns");

        long[] count = time(() -> search(query, new CountCollector()));
        long[] facet = time(() -> search(query, new FacetCollector()));
        long[] docRef = time(() -> search(query, new DocRefCollector()));
        OUT.printf(ROW_FORMAT, "no filter", candidates, ms(count), ms(facet), "");
        OUT.printf(ROW_FORMAT, "docref ordinals only", "", ms(docRef), "",
            String.format("%.1f", (median(docRef) - median(count)) / (double) candidates));

        for (Requester requester : getRequesters()) {
            RightsRequester rightsRequester = requester.create();
            long visible = search(query, filter(rightsRequester, new CountCollector()));
            long[] filteredCount = time(() -> search(query, filter(rightsRequester, new CountCollector())));
            long[] filteredFacet = time(() -> search(query, filter(rightsRequester, new FacetCollector())));
            OUT.printf(ROW_FORMAT, requester.name + " (warm)", visible, ms(filteredCount), ms(filteredFacet),
                String.format("%.1f", (median(filteredCount) - median(count)) / (double) candidates));

            // Cold verdicts: an unknown group makes a new requester, with the same visible rows.
            int[] settled = new int[1];
            long[] cold = time(() -> {
                RightsRequester coldRequester = requester.create("xwiki:XWiki.Cold" + this.coldRequesters++);
                search(query, filter(coldRequester, new CountCollector()));
                settled[0] = countSettled(this.view.getVerdicts(coldRequester), this.view);
            });
            OUT.printf(ROW_FORMAT, requester.name + " (cold)", "", ms(cold), "",
                String.format("%.1f", (median(cold) - median(count)) / (double) candidates));
            OUT.printf("  %d entities settled by the cold query, %.2f µs per settlement%n", settled[0],
                (median(cold) - median(filteredCount)) / 1000.0 / Math.max(1, settled[0]));
        }
    }

    private Collector filter(RightsRequester requester, Collector delegate)
    {
        RightsCollector collector = new RightsCollector(requester, this.view);
        collector.setDelegate(delegate);
        return collector;
    }

    private long search(Query query, Collector collector) throws IOException
    {
        this.searcher.search(query, collector);
        Collector delegate = collector instanceof RightsCollector ? ((RightsCollector) collector).getDelegate()
            : collector;
        long count = ((CountCollector) delegate).count;
        sink += count;
        return count;
    }

    private static int countSettled(int[] verdicts, RightsView view)
    {
        int count = 0;
        for (int entity = 0; entity < view.getEntities().size(); entity++) {
            if (VerdictArrays.get(verdicts, entity) != RightsView.UNKNOWN) {
                count++;
            }
        }
        return count;
    }

    /**
     * Something to measure.
     */
    @FunctionalInterface
    private interface Task
    {
        void run() throws IOException;
    }

    private long[] time(Task task)
    {
        long[] times = new long[this.parameters.iterations];
        try {
            for (int i = 0; i < WARMUPS; i++) {
                task.run();
            }
            for (int i = 0; i < times.length; i++) {
                long start = System.nanoTime();
                task.run();
                times[i] = System.nanoTime() - start;
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        Arrays.sort(times);
        return times;
    }

    private static long median(long[] times)
    {
        return times[times.length / 2];
    }

    private static String ms(long[] times)
    {
        return String.format("%.1f", median(times) / NANOS_PER_MILLI);
    }

    private static void print(String name, long[] times)
    {
        OUT.printf("  %-28s %10.1f ms (min %.1f, max %.1f)%n", name, median(times) / NANOS_PER_MILLI,
            times[0] / NANOS_PER_MILLI, times[times.length - 1] / NANOS_PER_MILLI);
    }

    private static long usedHeap()
    {
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }
}

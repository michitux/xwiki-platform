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
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.solr.client.solrj.SolrClient;
import org.apache.solr.client.solrj.SolrQuery;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.client.solrj.SolrServerException;
import org.apache.solr.client.solrj.impl.HttpJdkSolrClient;
import org.apache.solr.client.solrj.response.QueryResponse;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrDocumentList;
import org.apache.solr.common.SolrInputDocument;
import org.apache.solr.common.params.CursorMarkParams;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.common.util.JavaBinCodec;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;
import org.xwiki.security.authorization.RuleState;

/**
 * End-to-end benchmark of the rights filter in a real search core: loads a synthetic farm (the structure of
 * {@link BenchmarkIndex}, its documents being clones of the rows of real XWiki documents) into a Solr server, and runs
 * the request of XWiki's search UI with and without the filter. Not a test: run its {@link #main(String[])} with a
 * command:
 * <ul>
 * <li>{@code templates <core URL> <file>}: save the rows of the documents of a core, to clone them;</li>
 * <li>{@code load <core URL> <file>}: load the original rows and the synthetic farm (parameters as for
 * {@link RightsFilterBenchmark}, {@code benchmark.*} system properties);</li>
 * <li>{@code query <core URL>}: run the search requests;</li>
 * <li>{@code commits <core URL> <file>}: time soft commits after typical changes.</li>
 * </ul>
 *
 * @version $Id$
 */
public final class SolrEndToEndBenchmark
{
    private static final PrintStream OUT = System.out;

    private static final String DOCREF = RightsViewBuilder.DOCREF_FIELD;

    private static final String RULES = RightsViewBuilder.RULES_FIELD;

    private static final String ID = "id";

    /** The fields Solr fills (copy fields, internal fields), which XWiki doesn't send. */
    private static final Set<String> COMPUTED_FIELDS = Set.of("_version_", "_root_", "author_display_sort",
        "comment_", "doccontent_", "doccontentraw_", "filename_exact", "lang", "name_exact", "space", "title_",
        "title_sort");

    private static final int BATCH_SIZE = 500;

    private static final double NANOS_PER_MILLI = 1_000_000.0;

    private final SolrClient client;

    private SolrEndToEndBenchmark(String coreURL)
    {
        this.client = new HttpJdkSolrClient.Builder(coreURL).withRequestTimeout(10, TimeUnit.MINUTES).build();
    }

    /**
     * @param args the command and its arguments
     * @throws Exception if the benchmark fails
     */
    public static void main(String[] args) throws Exception
    {
        SolrEndToEndBenchmark benchmark = new SolrEndToEndBenchmark(args[1]);
        try {
            switch (args[0]) {
                case "templates":
                    benchmark.saveTemplates(Paths.get(args[2]));
                    break;
                case "load":
                    benchmark.load(Paths.get(args[2]));
                    break;
                case "query":
                    benchmark.query();
                    break;
                case "commits":
                    benchmark.commits(Paths.get(args[2]));
                    break;
                default:
                    throw new IllegalArgumentException("Unknown command " + args[0]);
            }
        } finally {
            benchmark.client.close();
        }
    }

    // Templates

    private void saveTemplates(Path file) throws IOException, SolrServerException
    {
        List<SolrDocument> rows = new ArrayList<>();
        SolrQuery query = new SolrQuery("*:*");
        query.setFields("*", DOCREF, RULES);
        query.setRows(1000);
        query.setSort(ID, SolrQuery.ORDER.asc);
        String cursor = CursorMarkParams.CURSOR_MARK_START;
        while (true) {
            query.set(CursorMarkParams.CURSOR_MARK_PARAM, cursor);
            QueryResponse response = this.client.query(query);
            rows.addAll(response.getResults());
            String next = response.getNextCursorMark();
            if (next.equals(cursor)) {
                break;
            }
            cursor = next;
        }
        try (OutputStream out = Files.newOutputStream(file); JavaBinCodec codec = new JavaBinCodec()) {
            codec.marshal(rows, out);
        }
        OUT.printf("Saved %d rows%n", rows.size());
    }

    @SuppressWarnings("unchecked")
    private static List<SolrDocument> readTemplates(Path file) throws IOException
    {
        try (InputStream in = Files.newInputStream(file); JavaBinCodec codec = new JavaBinCodec()) {
            return (List<SolrDocument>) codec.unmarshal(in);
        }
    }

    // Load

    /**
     * The rows of a real document, to clone.
     */
    private static final class Template
    {
        private final String key;

        private final List<SolrDocument> rows = new ArrayList<>();

        Template(String key)
        {
            this.key = key;
        }
    }

    /**
     * The parts of the reference of a synthetic document.
     */
    private static final class Target
    {
        private final String key;

        private final String wiki;

        private final List<String> spaces;

        private final String name;

        Target(String key)
        {
            this.key = key;
            int wikiEnd = key.indexOf(':');
            this.wiki = key.substring(0, wikiEnd);
            List<String> parts = Arrays.asList(key.substring(wikiEnd + 1).split("\\."));
            this.spaces = parts.subList(0, parts.size() - 1);
            this.name = parts.get(parts.size() - 1);
        }

        String getSpace()
        {
            return String.join(".", this.spaces);
        }

        String getFullName()
        {
            return getSpace() + '.' + this.name;
        }

        List<String> getPrefixes()
        {
            List<String> prefixes = new ArrayList<>();
            for (int i = 1; i <= this.spaces.size(); i++) {
                prefixes.add(String.join(".", this.spaces.subList(0, i)));
            }
            return prefixes;
        }

        List<String> getFacets()
        {
            List<String> facets = new ArrayList<>();
            List<String> prefixes = getPrefixes();
            for (int i = 0; i < prefixes.size(); i++) {
                facets.add(i + "/" + prefixes.get(i) + '.');
            }
            return facets;
        }
    }

    /**
     * A change of the index, as a commit brings.
     */
    @FunctionalInterface
    private interface Change
    {
        List<SolrInputDocument> get(int iteration);
    }

    private void commits(Path templatesFile) throws IOException, SolrServerException
    {
        List<Template> templates = new ArrayList<>(readTemplatesByKey(templatesFile).values());
        templates.removeIf(template -> getDefaultRow(template) == null || template.rows.size() > 60);
        BenchmarkParameters parameters = BenchmarkParameters.fromSystemProperties();
        BenchmarkIndex index = new BenchmarkIndex(parameters);
        Random random = new Random(parameters.seed);
        OUT.printf("Soft commit after a change (ms, median and max of %d commits, each on top of the previous ones)%n",
            parameters.iterations);
        timeCommits("no change", parameters.iterations, i -> List.of());
        timeCommits("500 new pages", parameters.iterations, i -> {
            List<SolrInputDocument> rows = new ArrayList<>();
            for (int page = 0; page < 500; page++) {
                String key = index.spaceKey(random.nextInt(parameters.spaces)) + "NewPage" + i + '_' + page;
                rows.addAll(cloneDocument(templates.get(random.nextInt(templates.size())), new Target(key),
                    List.of()));
            }
            return rows;
        });
        timeCommits("1 profile with changed rules", parameters.iterations, i -> {
            String key = BenchmarkIndex.userKey(random.nextInt(parameters.users));
            String group = BenchmarkIndex.groupKey(random.nextInt(parameters.groups));
            List<String> rules =
                List.of(BenchmarkIndex.rule(key, 0, RuleState.ALLOW, List.of("edit"), List.of(key), List.of(group)));
            return cloneDocument(templates.get(0), new Target(key), rules);
        });
        timeCommits("1 space restricted", parameters.iterations, i -> {
            String key = index.spaceKey(random.nextInt(parameters.spaces));
            return cloneDocument(templates.get(0), new Target(key + "WebPreferences" + i),
                BenchmarkIndex.restrictedSpaceRules(key, BenchmarkIndex.groupKey(0)));
        });
    }

    private void timeCommits(String name, int iterations, Change change) throws IOException, SolrServerException
    {
        long[] times = new long[iterations];
        for (int i = 0; i < iterations; i++) {
            List<SolrInputDocument> rows = change.get(i);
            if (!rows.isEmpty()) {
                this.client.add(rows);
            }
            long start = System.nanoTime();
            // A soft commit that waits for the new searcher, whose view the rights listener builds.
            this.client.commit(true, true, true);
            times[i] = System.nanoTime() - start;
        }
        Arrays.sort(times);
        OUT.printf("  %-36s %8.0f %8.0f%n", name, times[times.length / 2] / NANOS_PER_MILLI,
            times[times.length - 1] / NANOS_PER_MILLI);
    }

    /**
     * @param docRef the value of the docref field of an exported index, a key or a reference serialized with XWiki's
     *     default serializer for indexes exported before keys were introduced
     * @return the readable name of the document
     */
    private static String getName(String docRef)
    {
        return docRef.contains("/") ? TestKeys.name(docRef) : docRef;
    }

    private static Map<String, Template> readTemplatesByKey(Path file) throws IOException
    {
        Map<String, Template> templatesByKey = new LinkedHashMap<>();
        for (SolrDocument row : readTemplates(file)) {
            Object docRef = row.getFieldValue(DOCREF);
            if (docRef != null) {
                templatesByKey.computeIfAbsent(getName(docRef.toString()), Template::new).rows.add(row);
            }
        }
        return templatesByKey;
    }

    private void load(Path templatesFile) throws Exception
    {
        List<SolrDocument> originalRows = readTemplates(templatesFile);
        Map<String, Template> templatesByKey = new LinkedHashMap<>();
        List<SolrInputDocument> originals = new ArrayList<>();
        for (SolrDocument row : originalRows) {
            originals.add(copy(row));
            Object docRef = row.getFieldValue(DOCREF);
            if (docRef != null) {
                templatesByKey.computeIfAbsent(getName(docRef.toString()), Template::new).rows.add(row);
            }
        }
        // Templates with a row of their default locale, which holds the rules, and not too many rows.
        List<Template> templates = new ArrayList<>();
        Template preferencesTemplate = null;
        Template profileTemplate = null;
        for (Template template : templatesByKey.values()) {
            if (template.rows.size() <= 60 && getDefaultRow(template) != null) {
                templates.add(template);
                if (template.key.endsWith(".WebPreferences") && preferencesTemplate == null) {
                    preferencesTemplate = template;
                } else if (template.key.equals("xwiki:XWiki.Admin")) {
                    profileTemplate = template;
                }
            }
        }
        OUT.printf("%d original rows, %d templates%n", originals.size(), templates.size());

        AtomicLong sent = new AtomicLong();
        long start = System.nanoTime();
        ExecutorService executor = Executors.newFixedThreadPool(Integer.getInteger("benchmark.loadThreads", 8));
        List<Future<?>> pending = new ArrayList<>();
        List<SolrInputDocument> batch = new ArrayList<>(originals);
        BenchmarkParameters parameters = BenchmarkParameters.fromSystemProperties();
        BenchmarkIndex index = new BenchmarkIndex(parameters);
        Template preferences = preferencesTemplate;
        Template profile = profileTemplate;
        index.generateDocuments((key, rules, rowCount) -> {
            Template template;
            if (key.endsWith("Preferences")) {
                template = preferences;
            } else if (key.startsWith(BenchmarkIndex.MAIN_WIKI + "XWiki.User") && profile != null) {
                template = profile;
            } else {
                template = templates.get(Math.floorMod(key.hashCode(), templates.size()));
            }
            batch.addAll(cloneDocument(template, new Target(key), rules));
            if (batch.size() >= BATCH_SIZE) {
                List<SolrInputDocument> toSend = new ArrayList<>(batch);
                batch.clear();
                pending.add(executor.submit(() -> send(toSend, sent, start)));
                waitIfTooMany(pending);
            }
        });
        pending.add(executor.submit(() -> send(new ArrayList<>(batch), sent, start)));
        for (Future<?> future : pending) {
            future.get();
        }
        executor.shutdown();
        this.client.commit();
        OUT.printf("Loaded %d rows in %.1f s%n", sent.get(), (System.nanoTime() - start) / NANOS_PER_MILLI / 1000);
    }

    private static void waitIfTooMany(List<Future<?>> pending)
    {
        // Keep the memory bounded: wait for the oldest batches.
        while (pending.size() > 64) {
            try {
                pending.remove(0).get();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private Void send(List<SolrInputDocument> rows, AtomicLong sent, long start) throws IOException, SolrServerException
    {
        if (!rows.isEmpty()) {
            this.client.add(rows);
            long total = sent.addAndGet(rows.size());
            if (total / 100_000 != (total - rows.size()) / 100_000) {
                OUT.printf("  %d rows, %.0f rows/s%n", total,
                    total / ((System.nanoTime() - start) / NANOS_PER_MILLI / 1000));
            }
        }
        return null;
    }

    private static SolrDocument getDefaultRow(Template template)
    {
        for (SolrDocument row : template.rows) {
            if ((template.key + '_').equals(row.getFieldValue(ID))) {
                return row;
            }
        }
        return null;
    }

    private static SolrInputDocument copy(SolrDocument row)
    {
        SolrInputDocument copy = new SolrInputDocument();
        for (String field : row.getFieldNames()) {
            if (!isComputed(field)) {
                copy.setField(field, row.getFieldValues(field));
            }
        }
        return copy;
    }

    private static boolean isComputed(String field)
    {
        return COMPUTED_FIELDS.contains(field) || field.endsWith("_string_lowercase");
    }

    private static List<SolrInputDocument> cloneDocument(Template template, Target target, List<String> rules)
    {
        String from = template.key;
        String to = target.wiki + ':' + target.getFullName();
        List<SolrInputDocument> clones = new ArrayList<>(template.rows.size());
        for (SolrDocument row : template.rows) {
            SolrInputDocument clone = new SolrInputDocument();
            for (String field : row.getFieldNames()) {
                if (!isComputed(field) && !RULES.equals(field)) {
                    clone.setField(field, cloneValues(field, row.getFieldValues(field), from, to, target));
                }
            }
            clone.setField("docid", (long) clone.getFieldValue(ID).hashCode() * 31 + to.hashCode());
            clone.setField("hidden", false);
            if ((from + '_').equals(row.getFieldValue(ID)) && !rules.isEmpty()) {
                clone.setField(RULES, rules);
            }
            clones.add(clone);
        }
        return clones;
    }

    private static Object cloneValues(String field, Collection<Object> values, String from, String to,
        Target target)
    {
        switch (field) {
            case "wiki":
                return target.wiki;
            case "name":
                return target.name;
            case "fullname":
                return target.getFullName();
            case "space_exact":
                return target.getSpace();
            case "spaces":
                return target.spaces;
            case "space_prefix":
                return target.getPrefixes();
            case "space_facet":
                return target.getFacets();
            case DOCREF:
                return TestKeys.key(target.key);
            default:
                List<Object> cloned = new ArrayList<>(values.size());
                for (Object value : values) {
                    cloned.add(value instanceof String ? ((String) value).replace(from, to) : value);
                }
                return cloned;
        }
    }

    // Query

    /**
     * A user searching.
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

        /**
         * @return the filter query, as XWiki builds it
         */
        String getFilterQuery(String extraGroup)
        {
            List<String> allGroups = new ArrayList<>(this.groups);
            if (extraGroup != null) {
                allGroups.add(extraGroup);
            }
            return new RightsClause(TestKeys.key(this.user), allGroups.stream().map(TestKeys::key).toList(),
                BenchmarkIndex.RIGHTS, RightsFilterContract.SETTLEMENT_DEFAULT).encode();
        }

        private static String quote(String value)
        {
            return '\'' + value.replace("\\", "\\\\").replace("'", "\\'") + '\'';
        }
    }

    /**
     * @return the parameters of a request of the search UI (captured from XWiki 18.10), without the filters
     */
    private static ModifiableSolrParams getSearchParameters(String text)
    {
        ModifiableSolrParams params = new ModifiableSolrParams();
        params.set("q", text);
        params.set("mm", "2");
        for (String facet : List.of("type", "space_facet", "{!ex=locale}locale", "{!ex=author}author",
            "{!ex=creator}creator", "{!ex=date}date", "{!ex=creationdate}creationdate", "{!ex=class}class",
            "{!ex=mimetype}mimetype", "{!ex=attauthor}attauthor", "{!ex=attdate}attdate", "{!ex=attsize}attsize"))
        {
            params.add("facet.field", facet);
        }
        params.set("facet", "true");
        params.set("f.space_facet.facet.prefix", "0/");
        params.set("hl", "true");
        params.set("sort", "score desc");
        params.add("fq", "{!tag=hidden}hidden:(false)");
        params.add("fq", "{!tag=type}type:(\"DOCUMENT\")");
        params.add("fq", "{!tag=locale}locale:(\"en\" OR \"\")");
        params.set("rows", "10");
        params.set("ps", "15");
        params.set("ps2", "5");
        params.set("ps3", "10");
        params.set("tie", "0.1");
        params.set("xwiki.supportedLocales", "en");
        params.set("qf", "title^10.0 name^10.0\ndoccontent^2.0\nobjcontent^0.4 filename^0.4 attcontent^0.4 "
            + "doccontentraw^0.4\nauthor_display^0.08 creator_display^0.08\ncomment^0.016 "
            + "attauthor_display^0.016 spaces^0.016");
        params.set("pf", "title__^400.0 title_en^400.0 doccontent__^80.0 doccontent_en^80.0 filename^90.0 "
            + "attcontent__^70.0 attcontent_en^70.0 comment^50.0\nauthor_display^40.0 creator_display^40.0 "
            + "attauthor_display^20.0");
        params.set("pf2", "title__^200.0 title_en^200.0 doccontent__^40.0 doccontent_en^40.0 filename^45.0 "
            + "attcontent__^35.0 attcontent_en^35.0 comment^25.0 \nauthor_display^20.0 creator_display^20.0 "
            + "attauthor_display^10.0");
        params.set("pf3", "title__^300.0 title_en^300.0 doccontent__^60.0 doccontent_en^60.0 filename^67.5 "
            + "attcontent__^52.5 attcontent_en^52.5 comment^37.5 \nauthor_display^30.0 creator_display^30.0 "
            + "attauthor_display^15.0");
        return params;
    }

    private void query() throws IOException, SolrServerException
    {
        BenchmarkParameters parameters = BenchmarkParameters.fromSystemProperties();
        List<String> tenGroups = new ArrayList<>(List.of(BenchmarkIndex.ALL_GROUP));
        List<String> allGroups = new ArrayList<>(List.of(BenchmarkIndex.ALL_GROUP));
        for (int group = 0; group < parameters.groups; group++) {
            if (group < 10) {
                tenGroups.add(BenchmarkIndex.groupKey(group));
            }
            allGroups.add(BenchmarkIndex.groupKey(group));
        }
        List<Requester> requesters = List.of(new Requester("guest", "", List.of()),
            new Requester("user, 10 groups", BenchmarkIndex.userKey(1), tenGroups),
            new Requester(String.format("user, %d groups", allGroups.size()), BenchmarkIndex.userKey(2), allGroups),
            new Requester("local user of wiki2", "wiki2:XWiki.Local", List.of("wiki2:XWiki.XWikiAllGroup")));

        int iterations = parameters.iterations;
        int[] cold = new int[1];
        for (String text : System.getProperty("benchmark.texts", "*,xwiki,page,configuration,welcome").split(",")) {
            ModifiableSolrParams base = getSearchParameters(text);
            OUT.printf("%nSearch [%s] (ms: median of %d, wall time on the client / QTime in Solr)%n", text,
                iterations);
            OUT.printf("  %-28s %10s %16s %16s%n", "", "hits", "warm", "cold");
            print("no filter", time(base, iterations), null);
            for (Requester requester : requesters) {
                ModifiableSolrParams warm = new ModifiableSolrParams(base);
                warm.add("fq", requester.getFilterQuery(null));
                long[][] warmTimes = time(warm, iterations);
                long[][] coldTimes = new long[3][iterations];
                for (int i = 0; i < iterations; i++) {
                    ModifiableSolrParams coldParams = new ModifiableSolrParams(base);
                    coldParams.add("fq", requester.getFilterQuery("xwiki:XWiki.Cold" + cold[0]++));
                    long[] times = timeOnce(coldParams);
                    coldTimes[0][i] = times[0];
                    coldTimes[1][i] = times[1];
                    coldTimes[2][i] = times[2];
                }
                print(requester.name, warmTimes, coldTimes);
            }
        }

        if (Boolean.getBoolean("benchmark.paging")) {
            OUT.printf("%nPaging [*] for user, 10 groups (warm)%n");
            for (int start : new int[] { 0, 100, 1000, 10000 }) {
                ModifiableSolrParams params = getSearchParameters("*");
                params.add("fq", requesters.get(1).getFilterQuery(null));
                params.set("start", start);
                long[][] times = time(params, iterations);
                OUT.printf("  start=%-21d %10d %16s%n", start, times[2][0], format(times));
            }
        }
    }

    private long[][] time(ModifiableSolrParams params, int iterations) throws IOException, SolrServerException
    {
        // Warm up.
        timeOnce(params);
        long[][] times = new long[3][iterations];
        for (int i = 0; i < iterations; i++) {
            long[] once = timeOnce(params);
            times[0][i] = once[0];
            times[1][i] = once[1];
            times[2][i] = once[2];
        }
        return times;
    }

    /**
     * @return the wall time in ns, the QTime in ms and the number of hits
     */
    private long[] timeOnce(ModifiableSolrParams params) throws IOException, SolrServerException
    {
        long start = System.nanoTime();
        // POST, as XWiki does: the groups of a user can exceed the maximum length of a URL.
        QueryResponse response = this.client.query(params, SolrRequest.METHOD.POST);
        long wall = System.nanoTime() - start;
        SolrDocumentList results = response.getResults();
        return new long[] { wall, response.getQTime(), results.getNumFound() };
    }

    private static void print(String name, long[][] warm, long[][] cold)
    {
        OUT.printf("  %-28s %10d %16s %16s%n", name, warm[2][0], format(warm), cold != null ? format(cold) : "");
    }

    private static String format(long[][] times)
    {
        long[] wall = times[0].clone();
        long[] qtime = times[1].clone();
        Arrays.sort(wall);
        Arrays.sort(qtime);
        return String.format("%.0f / %d", wall[wall.length / 2] / NANOS_PER_MILLI, qtime[qtime.length / 2]);
    }
}

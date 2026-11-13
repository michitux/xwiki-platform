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

import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.lucene.index.IndexReader;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.solr.common.params.SolrParams;
import org.apache.solr.search.SolrIndexSearcher;
import org.apache.solr.search.SyntaxError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * The rights filter of a core: it prepares a {@link RightsView} for each searcher, removed when the reader of the
 * searcher closes, and decodes each distinct clause once into a {@link RightsRequester}. Loaded by
 * {@link RightsFilters} when the core runs on the Java version of XWiki.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class DefaultRightsFilter implements RightsFilter
{
    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultRightsFilter.class);

    /** The maximum weight of the cached requesters, see {@link #getWeight(RightsRequester)}. */
    private static final long MAX_REQUESTER_WEIGHT = 1_000_000;

    private final RightsViewBuilder builder;

    /** The view of each open searcher, by the cache key of its reader. */
    private final Map<IndexReader.CacheKey, RightsView> views = new ConcurrentHashMap<>();

    /** The requesters of the clauses, by clause (decoding a clause takes from 20 µs to 0.3 ms for 1,000 groups). */
    private final Cache<String, RightsRequester> requesters = Caffeine.newBuilder()
        .maximumWeight(MAX_REQUESTER_WEIGHT).<String, RightsRequester>weigher((clause, requester) -> getWeight(
            requester)).build();

    /**
     * @param verdictCacheSize the maximum size in bytes of the cached verdicts, or -1 for the default size
     */
    public DefaultRightsFilter(long verdictCacheSize)
    {
        this.builder =
            new RightsViewBuilder(verdictCacheSize > 0 ? new RightsVerdicts(verdictCacheSize) : new RightsVerdicts());
        LibraryCheck.run();
    }


    /**
     * @return the weight of a cached requester, which grows with its number of groups
     */
    private static int getWeight(RightsRequester requester)
    {
        return 1 + requester.getGroups().size();
    }

    @Override
    public void prepare(SolrIndexSearcher searcher)
    {
        IndexReader reader = searcher.getIndexReader();
        IndexReader.CacheHelper cacheHelper = reader.getReaderCacheHelper();
        if (cacheHelper == null) {
            LOGGER.error("The reader of searcher [{}] can't be followed, the rights filter will hide all documents",
                searcher.getName());
            return;
        }
        try {
            IndexReader.CacheKey key = cacheHelper.getKey();
            this.views.put(key, this.builder.build(reader));
            cacheHelper.addClosedListener(this.views::remove);
        } catch (Exception e) {
            // Without a view, the rights filter hides everything.
            LOGGER.error("Failed to build the rights of searcher [{}], the rights filter will hide all documents",
                searcher.getName(), e);
        }
    }

    /**
     * @param searcher a searcher
     * @return the view of the searcher, or {@code null} if it has none
     */
    RightsView getView(IndexSearcher searcher)
    {
        IndexReader.CacheHelper cacheHelper = searcher.getIndexReader().getReaderCacheHelper();
        return cacheHelper != null ? this.views.get(cacheHelper.getKey()) : null;
    }

    /**
     * @return the number of views of open searchers
     */
    int getViewCount()
    {
        return this.views.size();
    }

    @Override
    public Query parse(SolrParams localParams) throws SyntaxError
    {
        // The parameters in a canonical order, which identifies the clause.
        Map<String, String> parameters = new TreeMap<>();
        for (Iterator<String> names = localParams.getParameterNamesIterator(); names.hasNext();) {
            String name = names.next();
            parameters.put(name, localParams.get(name));
        }
        try {
            if (RightsClause.isProbe(parameters::get)) {
                return new MatchAllDocsQuery();
            }
            RightsRequester requester = this.requesters.get(parameters.toString(),
                key -> new RightsRequester(RightsClause.decode(parameters::get), this::getSubject));
            return new XWikiRightsQuery(requester, this);
        } catch (IllegalArgumentException e) {
            throw new SyntaxError("Invalid " + RightsFilterContract.PARSER + " filter: " + e.getMessage(), e);
        } catch (LinkageError e) {
            // A library of the core is missing or incompatible: XWiki checks the results itself.
            throw new SyntaxError(RightsFilterContract.UNAVAILABLE + ": " + e, e);
        }
    }

    private DocumentReference getSubject(String key)
    {
        DocumentReference reference = this.builder.findSubject(key);
        return reference != null ? reference : EntityKeys.getDocumentReference(key);
    }

    @Override
    public void close()
    {
        this.views.clear();
        this.requesters.invalidateAll();
    }
}

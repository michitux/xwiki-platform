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
package org.xwiki.search.solr.internal.rights;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import javax.inject.Inject;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.solr.client.solrj.SolrQuery;
import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.search.solr.internal.api.SolrConfiguration;
import org.xwiki.search.solr.internal.api.SolrInstance;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsClause;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsFilterContract;
import org.xwiki.search.solr.internal.rightsfilter.contract.RightsTableCodec;
import org.xwiki.search.solr.internal.rightsfilter.contract.ViewRights;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.AuthorizationManagerConfiguration;
import org.xwiki.security.authorization.RightDescription;
import org.xwiki.security.authorization.internal.SettlementRights;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.user.group.GroupManager;
import org.xwiki.user.group.WikiTarget;
import org.xwiki.wiki.descriptor.WikiDescriptorManager;

/**
 * Builds the clause of the rights filter of the search core ({@code {!xwikirights ...}}, see {@link RightsClause}),
 * which makes Solr keep only the documents the user may view, so that the results, the counts and the facets only
 * consider them. The filter relies on the indexed data described in {@link SolrRightsMetadataExtractor}.
 * <p>
 * The filter is only used when the search core supports it: it needs the Java version of XWiki, which a remote Solr
 * may not run. XWiki asks the core once (and again every few minutes while it doesn't), and otherwise only checks the
 * view right of the results itself, which makes counts and facets include documents the user can't view.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
@Component(roles = SolrRightsFilter.class)
@Singleton
public class SolrRightsFilter
{
    /** The hint of the default authorization settler. */
    private static final String DEFAULT_SETTLER = "default";

    /** The hint of the authorization settler where rules have priorities. */
    private static final String PRIORITY_SETTLER = "priority";

    /** How long to wait before asking again a search core that doesn't support the filter. */
    private static final long PROBE_RETRY_DELAY = TimeUnit.MINUTES.toNanos(5);

    private static final String ROOT_CAUSE = "Root cause: [{}]";

    @Inject
    private SolrConfiguration configuration;

    @Inject
    private AuthorizationManager authorizationManager;

    @Inject
    private AuthorizationManagerConfiguration authorizationConfiguration;

    @Inject
    private GroupManager groupManager;

    @Inject
    private WikiDescriptorManager wikiDescriptorManager;

    @Inject
    private Provider<SolrInstance> solrInstanceProvider;

    @Inject
    private Logger logger;

    private SettlementRights encodedSnapshot;

    private String encodedRights;

    /** {@code null} until the search core was asked, then whether it supports the filter. */
    private volatile Boolean available;

    private volatile long nextProbe;

    /**
     * @return {@code true} if the clause of the filter must be added to the queries
     */
    public boolean isEnabled()
    {
        return this.configuration.isRightsFilterEnabled() && getSettlement() != null && isAvailable();
    }

    /**
     * @return the name of the settlement of the search core matching the authorization settler of XWiki, or
     *     {@code null} if the search core doesn't support it
     */
    private String getSettlement()
    {
        String settler = this.authorizationConfiguration.getAuthorizationSettler();
        if (DEFAULT_SETTLER.equals(settler)) {
            return RightsFilterContract.SETTLEMENT_DEFAULT;
        } else if (PRIORITY_SETTLER.equals(settler)) {
            return RightsFilterContract.SETTLEMENT_PRIORITIZING;
        }
        return null;
    }

    private boolean isAvailable()
    {
        Boolean currentlyAvailable = this.available;
        if (Boolean.TRUE.equals(currentlyAvailable)
            || Boolean.FALSE.equals(currentlyAvailable) && System.nanoTime() < this.nextProbe)
        {
            return currentlyAvailable;
        }
        synchronized (this) {
            if (this.available == null || !this.available && System.nanoTime() >= this.nextProbe) {
                probe();
            }
            return this.available;
        }
    }

    private void probe()
    {
        SolrQuery query = new SolrQuery("*:*");
        query.setRows(0);
        query.addFilterQuery(RightsClause.probe());
        try {
            this.solrInstanceProvider.get().query(query);
            if (Boolean.FALSE.equals(this.available)) {
                this.logger.info("The search core now filters the results according to the view right.");
            }
            this.available = Boolean.TRUE;
        } catch (Exception e) {
            setUnavailable(e);
        }
    }

    private void setUnavailable(Exception cause)
    {
        if (!Boolean.FALSE.equals(this.available)) {
            this.logger.warn("The search core doesn't support filtering the results according to the view right, "
                + "XWiki checks the results itself, which makes counts and facets include documents the user may not "
                + "view. A remote Solr needs Java 21 or later and the libraries of the current search core. "
                + ROOT_CAUSE, ExceptionUtils.getRootCauseMessage(cause));
        }
        this.available = Boolean.FALSE;
        this.nextProbe = System.nanoTime() + PROBE_RETRY_DELAY;
    }

    /**
     * Tells if a query failed because the search core doesn't support the filter (anymore), e.g., after a remote Solr
     * was replaced. The filter is then not used until the search core supports it again.
     *
     * @param error the error of a query with the clause of the filter
     * @return {@code true} if the query failed because of the filter, and can be sent again without its clause
     */
    public boolean handleQueryError(Exception error)
    {
        for (Throwable cause : ExceptionUtils.getThrowableList(error)) {
            String message = cause.getMessage();
            if (message != null && (message.contains(RightsFilterContract.UNAVAILABLE)
                || message.contains("Unsupported format version") || message.contains("xwikirights")))
            {
                synchronized (this) {
                    setUnavailable(error);
                }
                return true;
            }
        }
        return false;
    }

    /**
     * @param user the user, {@code null} for the guest user
     * @return the clause filtering the results according to the view right of the user, or {@code null} if no
     *     filtering is needed
     */
    public String getFilterQuery(DocumentReference user)
    {
        // TODO: also skip the filter for users with programming right (and wiki owners), unless an extension rule
        // can deny them view.
        if (user != null && this.authorizationManager.isSuperAdmin(user)) {
            return null;
        }
        String settlement = getSettlement();
        if (settlement == null) {
            return null;
        }
        return new RightsClause(user != null ? EntityKeys.getKey(user) : null, getGroups(user), getEncodedRights(),
            settlement).encode();
    }

    private List<String> getGroups(DocumentReference user)
    {
        // The guest user isn't in any group.
        if (user == null) {
            return List.of();
        }

        // TODO: only the wikis of the search would be enough. Also, this unions the groups of all wikis, while XWiki
        // evaluates the rules of an entity with the groups of the wiki of the user and of the entity only: a rule
        // naming the local group of a third wiki matches here, but not in XWiki.
        Collection<DocumentReference> groups;
        try {
            if (user.getWikiReference().getName().equals(this.wikiDescriptorManager.getMainWikiId())) {
                groups = this.groupManager.getGroups(user, this.wikiDescriptorManager.getAllIds(), true);
            } else {
                groups = this.groupManager.getGroups(user, WikiTarget.ENTITY, true);
            }
        } catch (Exception e) {
            // Without the groups, the user sees less, never more.
            this.logger.warn("Failed to get the groups of [{}] for filtering Solr results, ignoring them. "
                + ROOT_CAUSE, user, ExceptionUtils.getRootCauseMessage(e));
            this.logger.debug("Full stack trace:", e);
            return List.of();
        }

        Collection<String> serializedGroups = new TreeSet<>();
        for (DocumentReference group : groups) {
            serializedGroups.add(EntityKeys.getKey(group));
        }

        return new ArrayList<>(serializedGroups);
    }

    private String getEncodedRights()
    {
        SettlementRights snapshot = SettlementRights.get();
        synchronized (this) {
            if (this.encodedSnapshot != snapshot) {
                RightTable table = snapshot.getTable();
                List<RightDescription> rights = new ArrayList<>();
                for (int i = 0; i < table.size(); i++) {
                    rights.add(table.get(i));
                }
                this.encodedRights = RightsTableCodec.encode(ViewRights.select(rights));
                this.encodedSnapshot = snapshot;
            }
            return this.encodedRights;
        }
    }
}

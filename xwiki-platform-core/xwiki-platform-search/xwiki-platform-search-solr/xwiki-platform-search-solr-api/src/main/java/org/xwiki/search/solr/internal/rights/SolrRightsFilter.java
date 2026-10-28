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

import javax.inject.Inject;
import javax.inject.Singleton;

import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.search.solr.internal.api.SolrConfiguration;
import org.xwiki.security.authorization.AuthorizationManager;
import org.xwiki.security.authorization.internal.SettlementRights;
import org.xwiki.security.settlement.internal.RightTable;
import org.xwiki.security.settlement.internal.RightTableCodec;
import org.xwiki.security.settlement.internal.StringListCodec;
import org.xwiki.user.group.GroupManager;
import org.xwiki.user.group.WikiTarget;
import org.xwiki.wiki.descriptor.WikiDescriptorManager;

/**
 * Creates the {@code {!xwikirights}} filter query that makes Solr keep only the documents a user may view, applied
 * by the search core's rights filter (see {@link SolrRightsMetadataExtractor} for the indexed data it relies on).
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
@Component(roles = SolrRightsFilter.class)
@Singleton
public class SolrRightsFilter
{
    private static final String PARSER = "xwikirights";

    @Inject
    private SolrConfiguration configuration;

    @Inject
    private AuthorizationManager authorizationManager;

    @Inject
    private GroupManager groupManager;

    @Inject
    private WikiDescriptorManager wikiDescriptorManager;

    @Inject
    private SolrRightsMetadataExtractor keys;

    @Inject
    private Logger logger;

    private RightTable encodedTable;

    private String encodedRights;

    /**
     * @return {@code true} if Solr queries should filter the documents the users may not view
     */
    public boolean isEnabled()
    {
        // TODO: rows indexed before the rights fields existed have no docref and are hidden by the filter, while
        // rules that aren't indexed yet make what they govern look public in counts and facets (the results are still
        // checked by the query executor). The search core of 18.10 is recreated, so every row is reindexed, but a
        // marker telling that the index holds all the rules is still needed for remote Solr instances and future
        // changes of the indexed rules: the filter should only be applied once it's there.
        return this.configuration.isRightsFilterEnabled();
    }

    /**
     * @param user the user, {@code null} for the guest user
     * @return the filter query keeping only the documents the user may view, or {@code null} if the user may view
     *     everything
     */
    public String getFilterQuery(DocumentReference user)
    {
        // TODO: also skip the filter for users with programming right (and wiki owners), unless an extension rule
        // can deny them view.
        if (user != null && this.authorizationManager.isSuperAdmin(user)) {
            return null;
        }

        WikiReference mainWiki = new WikiReference(this.wikiDescriptorManager.getMainWikiId());

        return String.format("{!%s user=%s groups=%s mainWiki=%s rights=%s}", PARSER,
            quote(user != null ? this.keys.getSubject(user) : ""), quote(StringListCodec.encode(getGroups(user))),
            quote(this.keys.getWikiKey(mainWiki)), quote(getEncodedRights()));
    }

    /**
     * @return all the groups of the user that can match a rule: the groups of its own wiki for a local user, and the
     *     groups of all the wikis for a global user
     */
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
                + "Root cause: [{}]", user, e.getMessage());
            this.logger.debug("Full stack trace:", e);
            return List.of();
        }

        Collection<String> serializedGroups = new TreeSet<>();
        for (DocumentReference group : groups) {
            serializedGroups.add(this.keys.getSubject(group));
        }

        return new ArrayList<>(serializedGroups);
    }

    private String getEncodedRights()
    {
        RightTable table = SettlementRights.get().getTable();
        synchronized (this) {
            if (this.encodedTable != table) {
                this.encodedRights = RightTableCodec.encode(table);
                this.encodedTable = table;
            }

            return this.encodedRights;
        }
    }

    /**
     * @return the value as a quoted local parameter value
     */
    private static String quote(String value)
    {
        return '\'' + value.replace("\\", "\\\\").replace("'", "\\'") + '\'';
    }
}

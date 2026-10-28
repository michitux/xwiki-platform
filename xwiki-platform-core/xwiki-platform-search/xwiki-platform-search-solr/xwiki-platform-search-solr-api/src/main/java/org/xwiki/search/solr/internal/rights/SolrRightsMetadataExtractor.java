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
import java.util.Locale;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.apache.solr.common.SolrInputDocument;
import org.slf4j.Logger;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.EntityType;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.EntityReferenceSerializer;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.search.solr.internal.api.FieldUtils;
import org.xwiki.security.SecurityReference;
import org.xwiki.security.SecurityReferenceFactory;
import org.xwiki.security.authorization.PortableSecurityRule;
import org.xwiki.security.authorization.Right;
import org.xwiki.security.authorization.RuleState;
import org.xwiki.security.authorization.SecurityEntryReader;
import org.xwiki.security.authorization.SecurityRule;
import org.xwiki.security.authorization.SecurityRuleEntry;
import org.xwiki.security.authorization.internal.SettlementRights;
import org.xwiki.security.settlement.internal.AccessState;
import org.xwiki.security.settlement.internal.RuleRelevance;
import org.xwiki.security.settlement.internal.RuleToken;

/**
 * Indexes the data the Solr rights filter needs to apply the view right inside Solr: the reference of the document of
 * each row and the security rules declared by documents.
 * <p>
 * The rules are read through the real {@link SecurityEntryReader}, including the rules added by extensions, and only
 * the ones that can affect the view right are indexed (see {@link RuleRelevance}). Nothing is expanded: implied
 * rights, implicit denies and inheritance are applied by the shared settlement when Solr evaluates the rules.
 * <p>
 * The rules are indexed on the row of the default locale of the document that declares them, with the key of the
 * entity they belong to: a document declares its own rules, a {@code WebPreferences} document also declares the rules
 * of its space and {@code XWiki.XWikiPreferences} also the rules of its wiki. Keys share one serialization, the one of
 * {@link FieldUtils#DOC_REF}: {@code wiki:} for a wiki, {@code wiki:A.B.} for a space and {@code wiki:A.B.Page} for a
 * document, so that a key is a prefix of the keys of the entities it contains.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
@Component(roles = SolrRightsMetadataExtractor.class)
@Singleton
public class SolrRightsMetadataExtractor
{
    private static final String SPACE_DOC = "WebPreferences";

    private static final String WIKI_SPACE = "XWiki";

    private static final String WIKI_DOC = "XWikiPreferences";

    @Inject
    private SecurityEntryReader securityEntryReader;

    @Inject
    private SecurityReferenceFactory securityReferenceFactory;

    @Inject
    private EntityReferenceSerializer<String> serializer;

    @Inject
    private Logger logger;

    /**
     * @param documentReference the reference of a document (its locale is ignored)
     * @return the value of {@link FieldUtils#DOC_REF} for the rows of that document, which is also its entity key
     */
    public String getDocumentKey(DocumentReference documentReference)
    {
        return this.serializer.serialize(documentReference.getLocale() != null
            ? new DocumentReference(documentReference, (Locale) null) : documentReference);
    }

    /**
     * @param spaceReference the reference of a space
     * @return the entity key of the space
     */
    public String getSpaceKey(SpaceReference spaceReference)
    {
        return this.serializer.serialize(spaceReference) + '.';
    }

    /**
     * @param wikiReference the reference of a wiki
     * @return the entity key of the wiki
     */
    public String getWikiKey(WikiReference wikiReference)
    {
        return this.serializer.serialize(wikiReference) + ':';
    }

    /**
     * @param reference a user or group reference, {@code null} for the guest user
     * @return the serialized reference, as used in the indexed rules
     */
    public String getSubject(DocumentReference reference)
    {
        return reference != null ? this.serializer.serialize(reference) : null;
    }

    /**
     * Add the rules declared by the document to the Solr document of its default locale.
     *
     * @param documentReference the reference of the document
     * @param solrDocument the Solr document of the default locale of the document
     */
    public void setRules(DocumentReference documentReference, SolrInputDocument solrDocument)
    {
        DocumentReference reference = documentReference.getLocale() != null
            ? new DocumentReference(documentReference, (Locale) null) : documentReference;

        List<String> tokens = new ArrayList<>();
        addTokens(reference, getDocumentKey(reference), tokens);

        SpaceReference spaceReference = reference.getLastSpaceReference();
        if (SPACE_DOC.equals(reference.getName())) {
            addTokens(spaceReference, getSpaceKey(spaceReference), tokens);
        } else if (WIKI_DOC.equals(reference.getName()) && WIKI_SPACE.equals(spaceReference.getName())
            && spaceReference.getParent().getType() == EntityType.WIKI) {
            // TODO: the reader adds a rule for the wiki owner, which comes from the wiki descriptor: changing the owner
            // must also reindex XWiki.XWikiPreferences.
            addTokens(reference.getWikiReference(), getWikiKey(reference.getWikiReference()), tokens);
        }

        for (String token : tokens) {
            solrDocument.addField(FieldUtils.ACL_RULES, token);
        }
    }

    private void addTokens(EntityReference entity, String key, List<String> tokens)
    {
        SettlementRights rights = SettlementRights.get();
        SecurityReference securityReference = this.securityReferenceFactory.newEntityReference(entity);

        Collection<SecurityRule> relevantRules;
        try {
            SecurityRuleEntry entry = this.securityEntryReader.read(securityReference);
            relevantRules = new RuleRelevance(rights.getTable(), 1L << Right.VIEW.ordinal())
                .filter(rights.getAdapter(), rights.getEnabledRights(securityReference), entry.getRules());
        } catch (Exception e) {
            // Fail closed: Solr hides what this entity governs.
            this.logger.warn("Failed to read the security rules of [{}], it will be hidden from Solr search results. "
                + "Root cause: [{}]", entity, e.getMessage());
            this.logger.debug("Full stack trace:", e);
            tokens.add(RuleToken.opaque(key, 0).encode());
            return;
        }

        int sequence = 0;
        for (SecurityRule rule : relevantRules) {
            tokens.add(toToken(rule, key, sequence++).encode());
        }
    }

    private RuleToken toToken(SecurityRule rule, String key, int sequence)
    {
        if (rule instanceof PortableSecurityRule portableRule && rule.getState() != RuleState.UNDETERMINED) {
            List<String> rights = new ArrayList<>();
            for (Right right : portableRule.getRights()) {
                rights.add(right.getName());
            }
            List<String> users = new ArrayList<>();
            for (DocumentReference user : portableRule.getUsers()) {
                users.add(getSubject(user));
            }
            List<String> groups = new ArrayList<>();
            for (DocumentReference group : portableRule.getGroups()) {
                groups.add(getSubject(group));
            }

            return new RuleToken(key, sequence,
                rule.getState() == RuleState.ALLOW ? AccessState.ALLOW : AccessState.DENY, rights, users, groups);
        }

        // TODO: rules that can't describe themselves as data (e.g., XarSecurityRule, which denies edit to simple users
        // on protected extension pages) make Solr hide the entity they belong to whenever they can affect the view
        // right. Extensions need a way to provide portable rules or Solr-side matchers.
        this.logger.debug("The security rule [{}] of [{}] can't be indexed, Solr will hide what it governs", rule, key);
        return RuleToken.opaque(key, sequence);
    }
}

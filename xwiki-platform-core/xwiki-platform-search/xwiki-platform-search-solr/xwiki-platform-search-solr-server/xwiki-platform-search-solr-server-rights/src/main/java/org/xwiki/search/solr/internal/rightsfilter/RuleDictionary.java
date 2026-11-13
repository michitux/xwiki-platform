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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.search.solr.internal.rightsfilter.contract.EntityKeys;
import org.xwiki.search.solr.internal.rightsfilter.contract.RuleToken;
import org.xwiki.security.authorization.SecurityRule;

/**
 * The rules indexed by the segments of a core, each decoded once however many rows and segments hold it, with the
 * number of live rows holding it. A rule identifies its entity, so that the live rules of an entity are the rules of
 * its key that are held by at least one live row.
 * <p>
 * Not thread safe: only the {@link RightsViewBuilder} of the core uses it, while building a view.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class RuleDictionary
{
    private static final Logger LOGGER = LoggerFactory.getLogger(RuleDictionary.class);

    /** Forget the shared strings when more rules than this were removed since and than there are strings. */
    private static final int MIN_REMOVED_RULES_BEFORE_RESET = 1000;

    private static final Comparator<IndexedRule> EVALUATION_ORDER =
        Comparator.comparingInt(IndexedRule::getSequence).thenComparing(IndexedRule::getEncoded);

    /** The rules by indexed value, or by {@link InvalidRule} for the values that can't be decoded. */
    private final Map<Object, IndexedRule> rules = new HashMap<>();

    private final Map<String, List<IndexedRule>> entityRules = new HashMap<>();

    /**
     * The strings shared by the rules. Strings of removed rules aren't removed individually: the map is replaced
     * after many rules were removed, the new rules sharing the strings of the new map.
     */
    private Map<String, String> strings = new HashMap<>();

    /**
     * The references of the users and groups of the rules, by key, shared by the rules and looked up (without adding)
     * by the requesters of the queries: matching equal references is faster when they are the same instance. Like the
     * strings, they're forgotten after many rules were removed.
     */
    private volatile Map<String, DocumentReference> subjects = new ConcurrentHashMap<>();

    private int removedRules;

    /**
     * A value that can't be decoded, which is evaluated as an opaque rule of the document of the row holding it.
     */
    private static final class InvalidRule
    {
        private final String docRef;

        private final String encoded;

        InvalidRule(String docRef, String encoded)
        {
            this.docRef = docRef;
            this.encoded = encoded;
        }

        @Override
        public boolean equals(Object obj)
        {
            return obj instanceof InvalidRule && this.docRef.equals(((InvalidRule) obj).docRef)
                && this.encoded.equals(((InvalidRule) obj).encoded);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(this.docRef, this.encoded);
        }
    }

    /**
     * @param encoded an indexed value
     * @return the rule, with one more reference, or {@code null} if the value can't be decoded
     */
    public IndexedRule retain(String encoded)
    {
        IndexedRule rule = this.rules.get(encoded);
        if (rule == null) {
            RuleToken token = decode(encoded);
            if (token == null) {
                return null;
            }
            rule = add(encoded, token.getEntityKey(), token.getSequence(), encoded, token.toRule(this::getSubject));
        }
        rule.retain();
        return rule;
    }

    /**
     * @param docRef the document of the row holding a value that can't be decoded
     * @param encoded the value
     * @return the opaque rule of the document, with one more reference
     */
    public IndexedRule retainInvalid(String docRef, String encoded)
    {
        InvalidRule key = new InvalidRule(docRef, encoded);
        IndexedRule rule = this.rules.get(key);
        if (rule == null) {
            // Fail closed on the document holding the invalid rule.
            LOGGER.warn("Invalid rule [{}], hiding the document [{}] holding it", encoded, docRef);
            rule = add(key, docRef, 0, encoded, null);
        }
        rule.retain();
        return rule;
    }

    private IndexedRule add(Object key, String entityKey, int sequence, String encoded, SecurityRule entityRule)
    {
        IndexedRule rule = new IndexedRule(key, intern(entityKey), sequence, encoded, entityRule);
        this.rules.put(key, rule);
        this.entityRules.computeIfAbsent(rule.getEntityKey(), k -> new ArrayList<>(1)).add(rule);
        return rule;
    }

    private static RuleToken decode(String encoded)
    {
        try {
            return RuleToken.decode(encoded);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Remove a reference to a rule, forgetting the rule when no row holds it anymore.
     *
     * @param rule the rule
     */
    public void release(IndexedRule rule)
    {
        if (rule.release() == 0) {
            this.rules.remove(rule.getDictionaryKey());
            List<IndexedRule> sameEntity = this.entityRules.get(rule.getEntityKey());
            sameEntity.remove(rule);
            if (sameEntity.isEmpty()) {
                this.entityRules.remove(rule.getEntityKey());
            }
            this.removedRules++;
            if (this.removedRules > MIN_REMOVED_RULES_BEFORE_RESET && this.removedRules > this.strings.size()) {
                this.strings = new HashMap<>();
                this.subjects = new ConcurrentHashMap<>();
                this.removedRules = 0;
            }
        }
    }

    private DocumentReference getSubject(String key)
    {
        return this.subjects.computeIfAbsent(key, EntityKeys::getDocumentReference);
    }

    /**
     * @param key the key of a user or group
     * @return the reference shared by the rules matching the user or group, or {@code null} if no rule matches it
     */
    public DocumentReference findSubject(String key)
    {
        return this.subjects.get(key);
    }

    /**
     * @param value a string
     * @return the instance of the string shared by the rules
     */
    public String intern(String value)
    {
        return this.strings.computeIfAbsent(value, v -> v);
    }

    /**
     * @param entityKey the key of an entity
     * @return the rules of the entity held by live rows, in evaluation order
     */
    public List<IndexedRule> getLiveRules(String entityKey)
    {
        List<IndexedRule> all = this.entityRules.getOrDefault(entityKey, List.of());
        List<IndexedRule> live = new ArrayList<>(all.size());
        for (IndexedRule rule : all) {
            if (rule.isLive()) {
                live.add(rule);
            }
        }
        live.sort(EVALUATION_ORDER);
        return live.isEmpty() ? List.of() : List.copyOf(live);
    }

    /**
     * @return the keys of the entities that have rules held by live rows
     */
    public Set<String> getLiveEntityKeys()
    {
        return this.entityRules.entrySet().stream().filter(entry -> entry.getValue().stream().anyMatch(
            IndexedRule::isLive)).map(Map.Entry::getKey).collect(Collectors.toSet());
    }
}

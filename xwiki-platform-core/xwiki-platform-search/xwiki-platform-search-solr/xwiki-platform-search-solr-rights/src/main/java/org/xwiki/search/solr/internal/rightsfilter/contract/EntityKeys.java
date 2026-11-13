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
package org.xwiki.search.solr.internal.rightsfilter.contract;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.xwiki.model.EntityType;
import org.xwiki.model.internal.reference.PathStringEntityReferenceSerializer;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.EntityReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.security.settlement.internal.LevelType;

/**
 * The keys of the entities (wikis, spaces and documents) and of the users and groups, as indexed and sent to the
 * search core. A key is the reference serialized with the {@code path} serializer, which encodes each name so that
 * keys only contain {@code [A-Za-z0-9%+_-]} besides the {@code /} separating the names; the keys of wikis and spaces
 * end with {@code /}. For instance: {@code xwiki/} for the main wiki, {@code xwiki/A/B/} for the space {@code A.B}
 * and {@code xwiki/A/B/Page} for a document in it. The key of a wiki or space is a prefix of the keys of all the
 * entities it contains (the main wiki excepted, which also contains the other wikis), and keys sort before the keys
 * they are a prefix of.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public final class EntityKeys
{
    /** The name of the main wiki. */
    public static final String MAIN_WIKI = "xwiki";

    /** The key of the main wiki. */
    public static final String MAIN_WIKI_KEY = MAIN_WIKI + '/';

    private static final char SEPARATOR = '/';

    /**
     * Holds the serializer, so that it's only loaded when keys are created (by XWiki): the search core only parses
     * keys, and doesn't need the dependencies of the serializer.
     */
    private static final class SerializerHolder
    {
        private static final PathStringEntityReferenceSerializer SERIALIZER =
            new PathStringEntityReferenceSerializer();
    }

    private EntityKeys()
    {
    }

    /**
     * @param reference the reference of a wiki, space or document (the locale of a document is ignored)
     * @return the key of the entity
     */
    public static String getKey(EntityReference reference)
    {
        if (reference.getType() == EntityType.DOCUMENT) {
            DocumentReference documentReference = reference instanceof DocumentReference document ? document
                : new DocumentReference(reference);
            return SerializerHolder.SERIALIZER.serialize(documentReference.getLocale() != null
                ? new DocumentReference(documentReference, (Locale) null) : documentReference);
        } else if (reference.getType() == EntityType.WIKI || reference.getType() == EntityType.SPACE) {
            return SerializerHolder.SERIALIZER.serialize(reference) + SEPARATOR;
        }
        throw new IllegalArgumentException("Not a wiki, space or document: " + reference);
    }

    /**
     * @param key the key of an entity
     * @return {@code true} if the entity is a document, {@code false} for a wiki or space
     */
    public static boolean isDocument(String key)
    {
        return key.charAt(key.length() - 1) != SEPARATOR;
    }

    /**
     * @param key the key of an entity
     * @return {@code true} if the entity is a wiki
     */
    public static boolean isWiki(String key)
    {
        return key.indexOf(SEPARATOR) == key.length() - 1;
    }

    /**
     * @param key a key
     * @return {@code true} if the key starts with the name of a wiki
     */
    public static boolean isValid(String key)
    {
        return key != null && key.indexOf(SEPARATOR) > 0;
    }

    /**
     * @param key the key of an entity
     * @return the keys of the spaces and the wiki containing the entity, the nearest first (the main wiki isn't
     *     included for an entity of another wiki)
     */
    public static List<String> getAncestorKeys(String key)
    {
        List<String> ancestors = new ArrayList<>();
        if (!isWiki(key)) {
            String ancestor = getParentKey(key);
            ancestors.add(ancestor);
            while (!isWiki(ancestor)) {
                ancestor = getParentKey(ancestor);
                ancestors.add(ancestor);
            }
        }
        return ancestors;
    }

    /**
     * @param key the key of an entity
     * @return the key of the wiki of the entity
     */
    public static String getWikiKey(String key)
    {
        int end = key.indexOf(SEPARATOR);
        if (end <= 0) {
            throw new IllegalArgumentException("Invalid key [" + key + "]");
        }
        return key.substring(0, end + 1);
    }

    /**
     * @param key the key of an entity
     * @return the reference of the wiki of the entity
     */
    public static WikiReference getWikiReference(String key)
    {
        String wikiKey = getWikiKey(key);
        return new WikiReference(decode(wikiKey.substring(0, wikiKey.length() - 1)));
    }

    /**
     * @param key the key of an entity
     * @return the type of level of the entity in the hierarchy of the rules
     */
    public static LevelType getLevelType(String key)
    {
        if (isDocument(key)) {
            return LevelType.DOCUMENT;
        } else if (key.equals(MAIN_WIKI_KEY)) {
            return LevelType.MAIN_WIKI;
        }
        return key.indexOf(SEPARATOR) == key.length() - 1 ? LevelType.WIKI : LevelType.SPACE;
    }

    /**
     * @param key the key of an entity
     * @return the key of the entity containing it (the main wiki for a sub-wiki), {@code null} for the main wiki
     */
    public static String getParentKey(String key)
    {
        if (key.equals(MAIN_WIKI_KEY)) {
            return null;
        }
        // The last separator, ignoring the one ending the key of a container.
        int end = key.lastIndexOf(SEPARATOR, key.length() - 2);
        return end >= 0 ? key.substring(0, end + 1) : MAIN_WIKI_KEY;
    }

    /**
     * @param key the key of a document
     * @return the reference of the document
     */
    public static DocumentReference getDocumentReference(String key)
    {
        if (!isDocument(key)) {
            throw new IllegalArgumentException("Not the key of a document [" + key + "]");
        }
        List<String> names = new ArrayList<>();
        int start = 0;
        for (int end = key.indexOf(SEPARATOR); end >= 0; end = key.indexOf(SEPARATOR, start)) {
            names.add(decode(key.substring(start, end)));
            start = end + 1;
        }
        if (names.size() < 2) {
            throw new IllegalArgumentException("Invalid key of a document [" + key + "]");
        }
        return new DocumentReference(names.get(0), names.subList(1, names.size()), decode(key.substring(start)));
    }

    private static String decode(String name)
    {
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Empty name in a key");
        }
        return URLDecoder.decode(name, StandardCharsets.UTF_8);
    }
}

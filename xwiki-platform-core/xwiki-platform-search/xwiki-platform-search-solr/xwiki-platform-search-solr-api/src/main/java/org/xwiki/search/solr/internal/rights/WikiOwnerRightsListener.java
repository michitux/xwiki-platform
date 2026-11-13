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

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;

import org.xwiki.bridge.event.DocumentCreatedEvent;
import org.xwiki.bridge.event.DocumentUpdatedEvent;
import org.xwiki.component.annotation.Component;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.model.reference.SpaceReference;
import org.xwiki.model.reference.WikiReference;
import org.xwiki.observation.AbstractEventListener;
import org.xwiki.observation.event.Event;
import org.xwiki.search.solr.internal.api.SolrIndexer;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

/**
 * Reindexes the security rules of a wiki when its owner changes.
 * <p>
 * The owner of a wiki is stored in the wiki descriptor ({@code XWiki.XWikiServer<Id>} in the main wiki), and XWiki's
 * security entry reader adds a rule allowing the owner to administrate the wiki (to program, for the main wiki) to the
 * rules of the wiki, which Solr indexes on the row of {@code XWiki.XWikiPreferences} (see
 * {@link SolrRightsMetadataExtractor}). That document is reindexed when the owner in the descriptor changes, also when a
 * descriptor is created.
 * <p>
 * The descriptor cache, which the security entry reader reads the owner from, is updated by a listener with the cache
 * invalidation priority, so it's up to date when the indexer reads the rules.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
@Component
@Named(WikiOwnerRightsListener.NAME)
@Singleton
public class WikiOwnerRightsListener extends AbstractEventListener
{
    /**
     * The name of the listener.
     */
    public static final String NAME = "org.xwiki.search.solr.internal.rights.WikiOwnerRightsListener";

    private static final String XWIKI_SPACE = "XWiki";

    private static final String DESCRIPTOR_PREFIX = "XWikiServer";

    private static final LocalDocumentReference SERVER_CLASS =
        new LocalDocumentReference(XWIKI_SPACE, "XWikiServerClass");

    private static final String OWNER = "owner";

    @Inject
    private Provider<SolrIndexer> solrIndexer;

    /**
     * Default constructor.
     */
    public WikiOwnerRightsListener()
    {
        super(NAME, new DocumentCreatedEvent(), new DocumentUpdatedEvent());
    }

    @Override
    public void onEvent(Event event, Object source, Object data)
    {
        XWikiDocument document = (XWikiDocument) source;
        DocumentReference reference = document.getDocumentReference();
        if (!isDescriptor(reference, (XWikiContext) data)) {
            return;
        }

        XWikiDocument originalDocument = document.getOriginalDocument();
        String previousOwner = originalDocument != null ? getOwner(originalDocument) : null;
        if (!Objects.equals(previousOwner, getOwner(document))) {
            String wikiId = reference.getName().substring(DESCRIPTOR_PREFIX.length()).toLowerCase(Locale.ROOT);
            this.solrIndexer.get().index(new DocumentReference(wikiId, XWIKI_SPACE, "XWikiPreferences"), false);
        }
    }

    private boolean isDescriptor(DocumentReference reference, XWikiContext xcontext)
    {
        String name = reference.getName();
        return name.length() > DESCRIPTOR_PREFIX.length() && name.startsWith(DESCRIPTOR_PREFIX)
            && reference.getParent()
                .equals(new SpaceReference(XWIKI_SPACE, new WikiReference(xcontext.getMainXWiki())));
    }

    /**
     * @return the owner stored in the descriptor, from the first descriptor object like the descriptor builder does
     */
    private String getOwner(XWikiDocument document)
    {
        List<BaseObject> objects = document.getXObjects(SERVER_CLASS);
        if (objects != null) {
            for (BaseObject object : objects) {
                if (object != null) {
                    return object.getStringValue(OWNER);
                }
            }
        }
        return null;
    }

}

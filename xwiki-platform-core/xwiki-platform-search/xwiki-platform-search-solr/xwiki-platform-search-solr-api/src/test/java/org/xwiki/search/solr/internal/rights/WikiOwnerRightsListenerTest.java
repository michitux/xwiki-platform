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

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.xwiki.bridge.event.DocumentCreatedEvent;
import org.xwiki.bridge.event.DocumentUpdatedEvent;
import org.xwiki.model.reference.DocumentReference;
import org.xwiki.model.reference.LocalDocumentReference;
import org.xwiki.search.solr.internal.api.SolrIndexer;
import org.xwiki.test.junit5.mockito.ComponentTest;
import org.xwiki.test.junit5.mockito.InjectMockComponents;
import org.xwiki.test.junit5.mockito.MockComponent;

import com.xpn.xwiki.XWikiContext;
import com.xpn.xwiki.doc.XWikiDocument;
import com.xpn.xwiki.objects.BaseObject;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link WikiOwnerRightsListener}.
 *
 * @version $Id$
 */
@ComponentTest
class WikiOwnerRightsListenerTest
{
    private static final LocalDocumentReference SERVER_CLASS = new LocalDocumentReference("XWiki", "XWikiServerClass");

    private static final DocumentReference DESCRIPTOR = new DocumentReference("xwiki", "XWiki", "XWikiServerSub");

    private static final DocumentReference SUB_PREFERENCES = new DocumentReference("sub", "XWiki", "XWikiPreferences");

    @InjectMockComponents
    private WikiOwnerRightsListener listener;

    @MockComponent
    private SolrIndexer indexer;

    private final XWikiContext xcontext = mock();

    @BeforeEach
    void beforeEach()
    {
        when(this.xcontext.getMainXWiki()).thenReturn("xwiki");
    }

    private static XWikiDocument descriptor(DocumentReference reference, String owner, XWikiDocument original)
    {
        XWikiDocument document = mock();
        when(document.getDocumentReference()).thenReturn(reference);
        when(document.getOriginalDocument()).thenReturn(original);
        if (owner != null) {
            BaseObject object = mock();
            when(object.getStringValue("owner")).thenReturn(owner);
            // The first object can be null when objects were removed.
            when(document.getXObjects(SERVER_CLASS)).thenReturn(Arrays.asList(null, object));
        }
        return document;
    }

    @Test
    void ownerChanged()
    {
        XWikiDocument original = descriptor(DESCRIPTOR, "XWiki.Alice", null);

        this.listener.onEvent(new DocumentUpdatedEvent(), descriptor(DESCRIPTOR, "XWiki.Bob", original),
            this.xcontext);

        verify(this.indexer).index(SUB_PREFERENCES, false);
        verifyNoMoreInteractions(this.indexer);
    }

    @Test
    void descriptorCreated()
    {
        XWikiDocument original = descriptor(DESCRIPTOR, null, null);

        this.listener.onEvent(new DocumentCreatedEvent(), descriptor(DESCRIPTOR, "XWiki.Alice", original),
            this.xcontext);

        verify(this.indexer).index(SUB_PREFERENCES, false);
        verifyNoMoreInteractions(this.indexer);
    }

    @Test
    void ownerUnchanged()
    {
        XWikiDocument original = descriptor(DESCRIPTOR, "XWiki.Alice", null);

        this.listener.onEvent(new DocumentUpdatedEvent(), descriptor(DESCRIPTOR, "XWiki.Alice", original),
            this.xcontext);

        verifyNoInteractions(this.indexer);
    }

    @Test
    void notADescriptor()
    {
        for (DocumentReference reference : List.of(new DocumentReference("sub", "XWiki", "XWikiServerSub"),
            new DocumentReference("xwiki", "Main", "XWikiServerSub"),
            new DocumentReference("xwiki", Arrays.asList("A", "XWiki"), "XWikiServerSub"),
            new DocumentReference("xwiki", "XWiki", "XWikiServer"))) {
            XWikiDocument original = descriptor(reference, "XWiki.Alice", null);
            this.listener.onEvent(new DocumentUpdatedEvent(), descriptor(reference, "XWiki.Bob", original),
                this.xcontext);
        }

        verifyNoInteractions(this.indexer);
    }
}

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

import org.apache.lucene.index.DocValues;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.SortedDocValues;
import org.apache.solr.search.DelegatingCollector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Forwards only the rows the requester may view, according to the {@link RightsView} of the searcher, which it asks
 * through the ordinal of the {@code docref} value of each row.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class RightsCollector extends DelegatingCollector
{
    private static final Logger LOGGER = LoggerFactory.getLogger(RightsCollector.class);

    private final RightsView.Requester requester;

    private SortedDocValues docRefs;

    private RightsView.Segment segment;

    /**
     * @param requester the user for whom the query is filtered
     * @param view the view of the searcher, {@code null} to hide every row
     */
    public RightsCollector(RightsRequester requester, RightsView view)
    {
        this.requester = view != null ? view.forRequester(requester) : null;
        if (view == null) {
            LOGGER.warn("No rights for the searcher, hiding all documents");
        }
    }

    @Override
    protected void doSetNextReader(LeafReaderContext context) throws IOException
    {
        super.doSetNextReader(context);

        if (this.requester != null) {
            this.docRefs = DocValues.getSorted(context.reader(), RightsViewBuilder.DOCREF_FIELD);
            this.segment = this.requester.segment(context.ord, this.docRefs.getValueCount());
        }
    }

    @Override
    public void collect(int doc) throws IOException
    {
        if (this.segment != null && this.docRefs.advanceExact(doc) && this.segment.isVisible(this.docRefs.ordValue()))
        {
            super.collect(doc);
        }
    }
}

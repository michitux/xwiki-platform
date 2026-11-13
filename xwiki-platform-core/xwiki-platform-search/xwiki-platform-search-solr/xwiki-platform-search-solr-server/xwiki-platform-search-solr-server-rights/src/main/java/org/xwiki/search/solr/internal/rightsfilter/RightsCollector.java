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
 * Forwards only the rows the requester may view: each row is mapped, through the ordinal of its {@code docref} value,
 * to the lowest entity declaring rights for its document, whose verdict is settled once per requester and entity.
 *
 * @version $Id$
 * @since 18.10.0RC1
 */
public class RightsCollector extends DelegatingCollector
{
    private static final Logger LOGGER = LoggerFactory.getLogger(RightsCollector.class);

    private final RightsRequester requester;

    private final RightsView view;

    private final int[] verdicts;

    private SortedDocValues docRefs;

    private int[] ordToEntity;

    /**
     * @param requester the user for whom the query is filtered
     * @param view the view of the searcher, {@code null} to hide every row
     */
    public RightsCollector(RightsRequester requester, RightsView view)
    {
        this.requester = requester;
        this.view = view;
        this.verdicts = view != null ? view.getVerdicts(requester) : null;
        if (view == null) {
            LOGGER.warn("No rights for the searcher, hiding all documents");
        }
    }

    @Override
    protected void doSetNextReader(LeafReaderContext context) throws IOException
    {
        super.doSetNextReader(context);

        if (this.view != null) {
            this.ordToEntity = this.view.getOrdToEntity(context.ord);
            this.docRefs = DocValues.getSorted(context.reader(), RightsViewBuilder.DOCREF_FIELD);
            if (this.ordToEntity == null || this.ordToEntity.length != this.docRefs.getValueCount()) {
                // The segment doesn't match the view: fail closed.
                LOGGER.warn("The rights don't match segment [{}], hiding its documents", context.ord);
                this.ordToEntity = null;
            }
        }
    }

    @Override
    public void collect(int doc) throws IOException
    {
        if (this.ordToEntity == null || !this.docRefs.advanceExact(doc)) {
            return;
        }

        int entity = this.ordToEntity[this.docRefs.ordValue()];
        if (entity < 0) {
            return;
        }

        byte verdict = VerdictArrays.get(this.verdicts, entity);
        if (verdict == RightsView.UNKNOWN) {
            verdict = this.view.settle(this.requester, this.verdicts, entity);
        }
        if (verdict == RightsView.ALLOW) {
            super.collect(doc);
        }
    }
}

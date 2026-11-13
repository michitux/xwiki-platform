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

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * The parameters of {@link RightsFilterBenchmark}, read from system properties prefixed with {@code benchmark.}. The
 * {@code benchmark.scale} property selects the defaults: {@code small} (3M rows, the default) or {@code large} (30M
 * rows, the pessimistic target scale of the "Solr rights" proposal).
 *
 * @version $Id$
 */
final class BenchmarkParameters
{
    private static final String PREFIX = "benchmark.";

    final Path directory;

    final int documents;

    final int rowsPerDocument;

    final int wikis;

    final int spaces;

    final int users;

    final int restrictedSpaces;

    final int restrictedDocuments;

    final int groups;

    final int updates;

    final int commitEvery;

    final int ramBufferMB;

    final long seed;

    final int iterations;

    private BenchmarkParameters()
    {
        boolean large = "large".equals(System.getProperty(PREFIX + "scale"));
        this.directory = Paths.get(System.getProperty(PREFIX + "directory",
            Paths.get(System.getProperty("java.io.tmpdir"), "rights-benchmark").toString()));
        this.documents = get("documents", large ? 3_000_000 : 300_000);
        this.rowsPerDocument = get("rowsPerDocument", 10);
        this.wikis = get("wikis", 10);
        this.spaces = get("spaces", large ? 500_000 : 50_000);
        this.users = get("users", large ? 150_000 : 15_000);
        this.restrictedSpaces = get("restrictedSpaces", large ? 30_000 : 3_000);
        this.restrictedDocuments = get("restrictedDocuments", large ? 20_000 : 2_000);
        this.groups = get("groups", large ? 5_000 : 1_000);
        this.updates = get("updates", large ? 50_000 : 5_000);
        this.commitEvery = get("commitEvery", 500);
        this.ramBufferMB = get("ramBufferMB", 64);
        this.seed = get("seed", 42);
        this.iterations = get("iterations", 5);
    }

    static BenchmarkParameters fromSystemProperties()
    {
        return new BenchmarkParameters();
    }

    private static int get(String name, int defaultValue)
    {
        return Integer.parseInt(System.getProperty(PREFIX + name, String.valueOf(defaultValue)));
    }

    /**
     * @return the parameters the generated index depends on
     */
    String describeIndex()
    {
        return String.format("documents=%d%nrowsPerDocument=%d%nwikis=%d%nspaces=%d%nusers=%d%nrestrictedSpaces=%d%n"
            + "restrictedDocuments=%d%ngroups=%d%nupdates=%d%ncommitEvery=%d%nramBufferMB=%d%nseed=%d%n",
            this.documents, this.rowsPerDocument, this.wikis, this.spaces, this.users, this.restrictedSpaces,
            this.restrictedDocuments, this.groups, this.updates, this.commitEvery, this.ramBufferMB, this.seed);
    }
}

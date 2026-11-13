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
package org.xwiki.test.docker.internal.junit5.solr;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import jakarta.inject.Named;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.input.CloseShieldInputStream;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.reflections.Reflections;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Network;
import org.testcontainers.images.builder.ImageFromDockerfile;
import org.testcontainers.solr.SolrContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import org.xwiki.component.annotation.Component;
import org.xwiki.search.solr.SolrCoreInitializer;
import org.xwiki.search.solr.internal.DefaultSolrConfiguration;
import org.xwiki.search.solr.internal.RemoteSolr;
import org.xwiki.search.solr.internal.search.SearchCoreInitializer;
import org.xwiki.test.docker.internal.junit5.AbstractContainerExecutor;
import org.xwiki.test.docker.internal.junit5.DockerTestUtils;
import org.xwiki.test.docker.junit5.DockerTestException;
import org.xwiki.test.docker.junit5.TestConfiguration;
import org.xwiki.test.docker.junit5.solr.SolrMode;
import org.xwiki.test.integration.maven.MavenResolver;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.Image;

/**
 * Create and execute the Docker Solr container for the tests.
 *
 * @version $Id$
 * @since 18.7.0RC1
 */
public class SolrContainerExecutor extends AbstractContainerExecutor
{
    /**
     * The network alias to use for the Solr container.
     */
    public static final String NETWORK_ALIAS = "xwikisolr";

    /**
     * The network port to use for the Solr container.
     */
    public static final int NETWORK_PORT = 8983;

    private static final Logger LOGGER = LoggerFactory.getLogger(SolrContainerExecutor.class);

    private static final String MINIMAL = "minimal";

    private static final String SOLR_IMAGE = "solr";

    private static final String IMAGE_VERSION_LABEL = "image-version";

    /**
     * Revision of the image running Solr on another Java version, to increment whenever a change is brought to it so
     * that it's rebuilt.
     */
    private static final int JAVA_IMAGE_REVISION = 1;

    private static final String JAVA_HOME = "/opt/java/openjdk";

    /**
     * The user of the official Solr image.
     */
    private static final String SOLR_USER = "8983";

    private static final int SHORT_IMAGE_ID_LENGTH = 12;
    
    /**
     * @param testConfiguration the configuration to build (Solr mode, debug mode, etc)
     * @param mavenResolver the Maven resolver to use to resolve Solr core artifacts
     * @throws Exception if the container fails to start
     */
    public void start(TestConfiguration testConfiguration, MavenResolver mavenResolver) throws Exception
    {
        SolrMode solrMode = testConfiguration.getSolrMode();
        if (solrMode == null) {
            // Default to embedded
            return;
        }

        switch (solrMode) {
            case EMBEDDED:
                // No container needed for embedded mode
                break;
            case REMOTE:
                startSolrContainer(testConfiguration, mavenResolver);
                break;
            default:
                throw new DockerTestException(String.format("Solr mode [%s] is not supported!", solrMode));
        }
    }

    /**
     * @param testConfiguration the configuration to build (blob store, debug mode, etc)
     */
    public void stop(TestConfiguration testConfiguration)
    {
        stopContainers();
    }

    private void startSolrContainer(TestConfiguration testConfiguration, MavenResolver mavenResolver) throws Exception
    {
        SolrContainer solrContainer = createSolrContainer(testConfiguration);

        String solrCoresPath = testConfiguration.getOutputDirectory() + "/solr/";

        // Resolve the cores artifacts
        Map<String, File> coreArtifacts =
            Map.of(SearchCoreInitializer.CORE_NAME, getCoreArtifact(SearchCoreInitializer.CORE_NAME, mavenResolver),
                MINIMAL, getCoreArtifact(MINIMAL, mavenResolver));

        // Get project's Solr major version
        String solrMajorVersion = mavenResolver.getPropertyFromCurrentPOM("solr.major.version");

        // Create the cores
        for (String coreName : findAllCores()) {
            addCoreToContainer(coreName, solrCoresPath, coreArtifacts, solrMajorVersion);
        }

        // Configure the container network
        solrContainer.withNetwork(Network.SHARED).withNetworkAliases(NETWORK_ALIAS);

        // We don't need Zookeeper for our use case since we only manipulate a single Solr instance
        solrContainer.withZookeeper(false);

        // Copy the cores file and make sure Solr has full control over them
        solrContainer.withCopyFileToContainer(MountableFile.forHostPath(solrCoresPath, 0777), "/var/solr/data");

        // XWiki needs the analysis-extras module
        solrContainer.addEnv("SOLR_MODULES", "analysis-extras");

        // Start the container
        start(solrContainer, testConfiguration);

        // Resolve the base URL
        String baseURL;
        if (testConfiguration.getServletEngine().isOutsideDocker()) {
            baseURL = getBaseURL(solrContainer.getHost(), solrContainer.getSolrPort());
        } else {
            baseURL = getBaseURL(NETWORK_ALIAS, NETWORK_PORT);
        }
        testConfiguration.getSolrMode().setBaseURL(baseURL);
    }

    private SolrContainer createSolrContainer(TestConfiguration testConfiguration) throws Exception
    {
        // No tag specified, use "9"
        // TODO: add support for Solr 10
        String solrTag = StringUtils.defaultIfBlank(testConfiguration.getRemoteSolrTag(), "9");
        String solrImage = String.format("%s:%s", SOLR_IMAGE, solrTag);
        String javaVersion = testConfiguration.getRemoteSolrJavaVersion();
        if (StringUtils.isBlank(javaVersion)) {
            return new SolrContainer(DockerImageName.parse(solrImage));
        }

        String imageName = getJavaImage(solrImage, solrTag, javaVersion, testConfiguration.isOffline());
        // The image exists only locally, it must not be pulled.
        DockerTestUtils.registerLocalImage(imageName);
        return new SolrContainer(DockerImageName.parse(imageName).asCompatibleSubstituteFor(SOLR_IMAGE));
    }

    /**
     * Build the official Solr image with another Java version, since no Solr 9 image is published for Java 21 (needed
     * by the rights filter of the search core) while Solr 9 supports it.
     */
    private String getJavaImage(String solrImage, String solrTag, String javaVersion, boolean offline)
        throws Exception
    {
        // The official Solr 9 image runs the JRE of the Eclipse Temurin image on Ubuntu Jammy: the JRE of another
        // version of the same image has the same layout and needs the same system libraries.
        String jreImage = String.format("eclipse-temurin:%s-jre-jammy", javaVersion);

        // Like the servlet container image with LibreOffice, the image is built once and named after the images it's
        // built from, which are pulled each time (unless offline), so that it's rebuilt when one of them is updated.
        String imageName = String.format("xwiki-solr-%s-java%s:%s-%s", solrTag, javaVersion,
            getImageId(solrImage, offline), getImageId(jreImage, offline));
        String imageVersion = String.valueOf(JAVA_IMAGE_REVISION);
        List<Image> images = DockerClientFactory.instance().client().listImagesCmd()
            .withReferenceFilter(imageName)
            .withLabelFilter(Map.of(IMAGE_VERSION_LABEL, imageVersion))
            .exec();
        if (images.isEmpty()) {
            LOGGER.info("(*) Build a dedicated Solr image running on Java [{}]...", javaVersion);
            // The second argument of the ImageFromDockerfile is here to indicate we won't delete the image at the end
            // of the test container execution.
            new ImageFromDockerfile(imageName, false).withFileFromString("Dockerfile", String.join("\n",
                "FROM " + solrImage,
                "USER root",
                "RUN rm -rf " + JAVA_HOME,
                String.format("COPY --from=%s %s %s", jreImage, JAVA_HOME, JAVA_HOME),
                // Back to the user of the official image.
                "USER " + SOLR_USER,
                // Increment JAVA_IMAGE_REVISION whenever this Dockerfile changes so that the image is rebuilt on all
                // machines needing it.
                String.format("LABEL %s=%s", IMAGE_VERSION_LABEL, imageVersion), "")).get();
        } else {
            LOGGER.info("(*) A Solr image running on Java [{}] is already available, no need to build one.",
                javaVersion);
        }

        return imageName;
    }

    /**
     * @return the short identifier of the image, pulled first unless offline
     */
    private String getImageId(String image, boolean offline) throws InterruptedException
    {
        // Not using try-with-resources since the global docker client should never be closed (triggers an
        // IllegalStateException)
        DockerClient client = DockerClientFactory.instance().client();
        if (!offline) {
            DockerImageName imageName = DockerImageName.parse(image);
            client.pullImageCmd(imageName.getRepository()).withTag(imageName.getVersionPart()).start()
                .awaitCompletion();
        }
        String imageId = StringUtils.removeStart(client.inspectImageCmd(image).exec().getId(), "sha256:");
        return imageId.substring(0, SHORT_IMAGE_ID_LENGTH);
    }

    private String getBaseURL(String host, int port)
    {
        return String.format("http://%s:%s/solr", host, port);
    }

    private void addCoreToContainer(String coreName, String solrCoresPath, Map<String, File> coreArtifacts,
        String solrMajorVersion) throws Exception
    {
        String coreDirectoryPath =
            solrCoresPath + RemoteSolr.DEFAULT_CORE_PREFIX + '_' + coreName + '_' + solrMajorVersion;
        File coreDirectory = new File(coreDirectoryPath);
        if (!coreDirectory.exists()) {
            coreDirectory.mkdirs();
        }

        File coreConfigurationFile = coreArtifacts.get(coreName);
        try (InputStream coreContent = new FileInputStream(coreConfigurationFile)) {
            LOGGER.info("    Unzipping configuration [{}] to [{}]", coreConfigurationFile.getAbsolutePath(),
                coreDirectoryPath);

            copyCoreConfiguration(coreContent, coreDirectory.toPath());
        }
    }

    private void copyCoreConfiguration(InputStream stream, Path corePath) throws IOException
    {
        try (ZipInputStream zstream = new ZipInputStream(stream)) {
            for (ZipEntry entry = zstream.getNextEntry(); entry != null; entry = zstream.getNextEntry()) {
                Path targetPath = corePath.resolve(entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(targetPath);
                } else {
                    FileUtils.copyInputStreamToFile(CloseShieldInputStream.wrap(zstream), targetPath.toFile());
                }
            }
        }
    }

    private File getCoreArtifact(String coreName, MavenResolver mavenResolver) throws Exception
    {
        return mavenResolver.getArtifactResolver().resolveArtifact(new DefaultArtifact("org.xwiki.platform",
            getCoreArtifactId(coreName), "zip", mavenResolver.getPlatformVersion())).getArtifact().getFile();
    }

    private String getCoreArtifactId(String coreName)
    {
        return SearchCoreInitializer.CORE_NAME.equals(coreName) ? DefaultSolrConfiguration.CORE_ARTIFACTID_SEARCH
            : DefaultSolrConfiguration.CORE_ARTIFACTID_MINIMAL;
    }

    private Set<String> findAllCores()
    {
        Set<String> namedValues = new HashSet<>();
        Reflections reflections = new Reflections("org.xwiki");

        Set<Class<? extends SolrCoreInitializer>> implementations =
            reflections.getSubTypesOf(SolrCoreInitializer.class);

        for (Class<? extends SolrCoreInitializer> implClass : implementations) {
            addComponentRoleHint(implClass, namedValues);
        }

        LOGGER.info("    Found the following Solr core initializers: {}", namedValues);

        return namedValues;
    }

    private void addComponentRoleHint(Class<?> componentClass, Set<String> hints)
    {
        Named namedAnnotation = componentClass.getAnnotation(Named.class);
        if (namedAnnotation != null) {
            hints.add(namedAnnotation.value());
        }

        javax.inject.Named javaxAnnotation = componentClass.getAnnotation(javax.inject.Named.class);
        if (javaxAnnotation != null) {
            hints.add(javaxAnnotation.value());
        }

        Component componentAnnotation = componentClass.getAnnotation(Component.class);
        if (componentAnnotation != null) {
            hints.addAll(List.of(componentAnnotation.hints()));
        }
    }
}

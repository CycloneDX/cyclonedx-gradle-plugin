/*
 * This file is part of CycloneDX Gradle Plugin.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * SPDX-License-Identifier: Apache-2.0
 * Copyright (c) OWASP Foundation. All Rights Reserved.
 */
package org.cyclonedx.gradle;

import static org.cyclonedx.gradle.CyclonedxPlugin.LOG_PREFIX;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.function.Consumer;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.model.MailingList;
import org.apache.maven.model.Model;
import org.apache.maven.model.Organization;
import org.apache.maven.model.Parent;
import org.apache.maven.model.Scm;
import org.apache.maven.model.building.DefaultModelBuilder;
import org.apache.maven.model.building.DefaultModelBuilderFactory;
import org.apache.maven.model.building.DefaultModelBuildingRequest;
import org.apache.maven.model.building.FileModelSource;
import org.apache.maven.model.building.ModelBuildingException;
import org.apache.maven.model.building.ModelBuildingRequest;
import org.apache.maven.model.building.ModelBuildingResult;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.maven.model.resolution.ModelResolver;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.ReaderFactory;
import org.codehaus.plexus.util.xml.pull.XmlPullParserException;
import org.cyclonedx.gradle.model.ComponentCreator;
import org.cyclonedx.model.Component;
import org.cyclonedx.model.ExternalReference;
import org.cyclonedx.model.LicenseChoice;
import org.cyclonedx.util.LicenseResolver;
import org.gradle.api.Project;
import org.gradle.api.artifacts.ModuleVersionIdentifier;
import org.gradle.api.artifacts.ResolvedArtifact;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.jspecify.annotations.Nullable;

/**
 * Ported from CycloneDX Maven plugin.
 */
class MavenHelper {

    private static final Logger LOGGER = Logging.getLogger(MavenHelper.class);
    private final Boolean includeLicenseText;
    private final Consumer<File> onPomRead;

    public MavenHelper(final Boolean includeLicenseText) {
        this(includeLicenseText, pomFile -> {});
    }

    /**
     * @param onPomRead receives every POM file this helper reads from disk beyond the artifact itself, so that the
     *                  caller can declare it as evidence the SBOM was produced from
     */
    MavenHelper(final Boolean includeLicenseText, final Consumer<File> onPomRead) {
        this.includeLicenseText = includeLicenseText;
        this.onPomRead = onPomRead;
    }

    /**
     * Resolves meta for an artifact. This method essentially does what an
     * 'effective pom' would do, but for an artifact instead of a project. This
     * method will attempt to resolve metadata at the lowest level of the
     * inheritance tree and work its way up.
     *
     * @param artifact
     *            the artifact to resolve metadata for
     * @param project
     *            the associated project for the artifact
     * @param component
     *            the component to populate data for
     */
    void getClosestMetadata(
            final File artifact,
            final MavenProject project,
            final Component component,
            final ModuleVersionIdentifier mid) {
        extractMetadata(project, component);
        extractParentMetadata(artifact, project, component, mid);
    }

    /**
     * Adds what the parents of a project declare and the component still lacks, except a description: a parent's
     * description describes the parent, not the component.
     */
    private void extractParentMetadata(
            final File artifact,
            final MavenProject project,
            final Component component,
            final ModuleVersionIdentifier mid) {
        final MavenProject parentProject;
        if (project.getParent() != null) {
            parentProject = project.getParent();
        } else if (project.getModel().getParent() != null) {
            parentProject = retrieveParentProject(artifact, project, mid);
        } else {
            parentProject = null;
        }
        if (parentProject != null) {
            extractMetadata(parentProject, component, false);
            extractParentMetadata(artifact, parentProject, component, mid);
        }
    }

    /**
     * Extracts data from a project and adds the data to the component.
     *
     * @param project
     *            the project to extract data from
     * @param component
     *            the component to add data to
     */
    public void extractMetadata(final MavenProject project, final Component component) {
        extractMetadata(project, component, true);
    }

    private void extractMetadata(
            final MavenProject project, final Component component, final boolean includeDescription) {
        if (component.getPublisher() == null) {
            // If we don't already have publisher information, retrieve it.
            if (project.getOrganization() != null) {
                component.setPublisher(project.getOrganization().getName());
            }
        }
        if (includeDescription && component.getDescription() == null) {
            // If we don't already have description information, retrieve it.
            component.setDescription(project.getDescription());
        }
        if (project.getOrganization() != null && project.getOrganization().getUrl() != null) {
            if (!doesComponentHaveExternalReference(component, ExternalReference.Type.WEBSITE)) {
                addExternalReference(
                        ExternalReference.Type.WEBSITE,
                        project.getOrganization().getUrl(),
                        component);
            }
        }
        if (project.getCiManagement() != null && project.getCiManagement().getUrl() != null) {
            if (!doesComponentHaveExternalReference(component, ExternalReference.Type.BUILD_SYSTEM)) {
                addExternalReference(
                        ExternalReference.Type.BUILD_SYSTEM,
                        project.getCiManagement().getUrl(),
                        component);
            }
        }
        if (project.getDistributionManagement() != null
                && project.getDistributionManagement().getDownloadUrl() != null) {
            if (!doesComponentHaveExternalReference(component, ExternalReference.Type.DISTRIBUTION)) {
                addExternalReference(
                        ExternalReference.Type.DISTRIBUTION,
                        project.getDistributionManagement().getDownloadUrl(),
                        component);
            }
        }
        // The repository a POM deploys to is where the component was published, which is not necessarily where it can
        // be downloaded from, so it is an intake. Schemas before 1.5 have no such type, and the reference is left out
        if (project.getDistributionManagement() != null
                && project.getDistributionManagement().getRepository() != null
                && project.getDistributionManagement().getRepository().getUrl() != null) {
            if (!doesComponentHaveExternalReference(component, ExternalReference.Type.DISTRIBUTION_INTAKE)) {
                addExternalReference(
                        ExternalReference.Type.DISTRIBUTION_INTAKE,
                        project.getDistributionManagement().getRepository().getUrl(),
                        component);
            }
        }
        if (project.getIssueManagement() != null && project.getIssueManagement().getUrl() != null) {
            if (!doesComponentHaveExternalReference(component, ExternalReference.Type.ISSUE_TRACKER)) {
                addExternalReference(
                        ExternalReference.Type.ISSUE_TRACKER,
                        project.getIssueManagement().getUrl(),
                        component);
            }
        }
        if (project.getMailingLists() != null && project.getMailingLists().size() > 0) {
            for (MailingList list : project.getMailingLists()) {
                if (list.getArchive() != null) {
                    if (!doesComponentHaveExternalReference(component, ExternalReference.Type.MAILING_LIST)) {
                        addExternalReference(ExternalReference.Type.MAILING_LIST, list.getArchive(), component);
                    }
                } else if (list.getSubscribe() != null) {
                    if (!doesComponentHaveExternalReference(component, ExternalReference.Type.MAILING_LIST)) {
                        addExternalReference(ExternalReference.Type.MAILING_LIST, list.getSubscribe(), component);
                    }
                }
            }
        }
        if (project.getScm() != null && project.getScm().getUrl() != null) {
            if (!doesComponentHaveExternalReference(component, ExternalReference.Type.VCS)) {
                addExternalReference(
                        ExternalReference.Type.VCS, project.getScm().getUrl(), component);
            }
        }
    }

    private void addExternalReference(
            final ExternalReference.Type referenceType, final String url, final Component component) {
        try {
            final URI uri = new URI(url.trim());
            final ExternalReference ref = new ExternalReference();
            ref.setType(referenceType);
            ref.setUrl(uri.toString());
            component.addExternalReference(ref);
        } catch (URISyntaxException e) {
            // throw it away
        }
    }

    private boolean doesComponentHaveExternalReference(final Component component, final ExternalReference.Type type) {
        if (component.getExternalReferences() != null
                && !component.getExternalReferences().isEmpty()) {
            for (final ExternalReference ref : component.getExternalReferences()) {
                if (type == ref.getType()) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable LicenseChoice resolveMavenLicenses(final List<org.apache.maven.model.License> projectLicenses) {
        final LicenseChoice licenseChoice = new LicenseChoice();
        for (org.apache.maven.model.License artifactLicense : projectLicenses) {
            boolean resolved = false;
            if (artifactLicense.getName() != null) {
                final LicenseChoice resolvedByName =
                        LicenseResolver.resolve(artifactLicense.getName(), includeLicenseText);
                if (resolvedByName != null) {
                    if (resolvedByName.getLicenses() != null
                            && !resolvedByName.getLicenses().isEmpty()) {
                        resolved = true;
                        licenseChoice.addLicense(resolvedByName.getLicenses().get(0));
                    } else if (resolvedByName.getExpression() != null) {
                        resolved = true;
                        licenseChoice.setExpression(resolvedByName.getExpression());
                    }
                }
            }
            if (artifactLicense.getUrl() != null && !resolved) {
                final LicenseChoice resolvedByUrl =
                        LicenseResolver.resolve(artifactLicense.getUrl(), includeLicenseText);
                if (resolvedByUrl != null) {
                    if (resolvedByUrl.getLicenses() != null
                            && !resolvedByUrl.getLicenses().isEmpty()) {
                        resolved = true;
                        licenseChoice.addLicense(resolvedByUrl.getLicenses().get(0));
                    } else if (resolvedByUrl.getExpression() != null) {
                        resolved = true;
                        licenseChoice.setExpression(resolvedByUrl.getExpression());
                    }
                }
            }
            if (artifactLicense.getName() != null && !resolved) {
                final org.cyclonedx.model.License license = new org.cyclonedx.model.License();
                ;
                license.setName(artifactLicense.getName().trim());
                final String licenseUrl = artifactLicense.getUrl();
                if (licenseUrl != null && !licenseUrl.trim().isEmpty()) {
                    try {
                        final URI uri = new URI(licenseUrl.trim());
                        license.setUrl(uri.toString());
                    } catch (URISyntaxException e) {
                        // throw it away
                    }
                }
                licenseChoice.addLicense(license);
            }
        }
        if (licenseChoice.getLicenses() == null && licenseChoice.getExpression() == null) {
            return null;
        }
        return licenseChoice;
    }

    /**
     * Retrieves the parent pom for an artifact (if any). The parent pom may contain
     * license, description, and other metadata whereas the artifact itself may not.
     *
     * @param artifact
     *            the artifact to retrieve the parent pom for
     * @param project
     *            the maven project the artifact is part of
     */
    @Nullable private MavenProject retrieveParentProject(
            final @Nullable File artifact, MavenProject project, final ModuleVersionIdentifier mid) {
        if (artifact == null || artifact.getParentFile() == null) {
            return null;
        }
        final Model model = project.getModel();
        if (model.getParent() != null) {
            final Parent parent = model.getParent();
            // Navigate out of version, artifactId, and first (possibly only) level of
            // groupId
            final StringBuilder getout = new StringBuilder("../../../");
            final int periods =
                    mid.getGroup().length() - mid.getGroup().replace(".", "").length();
            for (int i = 0; i < periods; i++) {
                getout.append("../");
            }
            final File parentFile = new File(
                    artifact.getParentFile(),
                    getout + parent.getGroupId().replace(".", "/") + "/" + parent.getArtifactId() + "/"
                            + parent.getVersion() + "/" + parent.getArtifactId() + "-" + parent.getVersion() + ".pom");
            if (parentFile.exists() && parentFile.isFile()) {
                try {
                    final File canonicalParentFile = parentFile.getCanonicalFile();
                    onPomRead.accept(canonicalParentFile);
                    return readPom(canonicalParentFile);
                } catch (Exception e) {
                    LOGGER.error("{} An error occurred retrieving an artifacts parent pom", LOG_PREFIX, e);
                }
            }
        }
        return null;
    }

    /**
     * Extracts a pom from an artifacts jar file and creates a MavenProject from it.
     *
     * @param artifact
     *            the artifact to extract the pom from
     * @return a Maven project
     */
    @Nullable MavenProject extractPom(final @Nullable File artifact, final ModuleVersionIdentifier mid) {
        if (artifact != null && artifact.exists()) {
            try {
                LOGGER.debug("{} extractPom {}", LOG_PREFIX, artifact.getName());
                if (artifact.getName().endsWith(".pom")) {
                    return readPom(artifact);
                }
                if (!artifact.getName().endsWith(".jar")) {
                    LOGGER.debug("{} Skipping pom extraction of non jar artifact: {}", LOG_PREFIX, artifact.getName());
                    return null;
                }
                final JarFile jarFile = new JarFile(artifact);
                final JarEntry entry =
                        jarFile.getJarEntry("META-INF/maven/" + mid.getGroup() + "/" + mid.getName() + "/pom.xml");
                if (entry != null) {
                    try (final InputStream input = jarFile.getInputStream(entry)) {
                        return readPom(input);
                    }
                }
            } catch (IOException e) {
                LOGGER.error("{} An error occurred attempting to extract POM from artifact", LOG_PREFIX, e);
            }
        }
        return null;
    }

    /**
     * The Component Creator a POM declares itself (ADR 0014): its organization URL, else its scm URL, with its
     * organization's name. What it inherits is left out, since a parent can belong to someone else: many libraries
     * extend {@code org.sonatype.oss:oss-parent}, whose scm would name Sonatype as their creator. Whether an element
     * is declared is read from {@code declared}, its value from {@code values}, which for an Effective POM is
     * interpolated. A url that is no web address and a name left with a placeholder name no creator.
     *
     * @param declared the POM as written
     * @param values the POM to take the values from, the Effective POM or the POM as written
     * @return the creator, or null when the POM declares neither URL
     */
    static @Nullable ComponentCreator declaredCreator(final Model declared, final Model values) {
        String name = null;
        String url = null;
        // Maven inherits the organization only where a POM declares none, so a declared one holds nothing inherited
        final Organization organization = values.getOrganization();
        if (declared.getOrganization() != null && organization != null) {
            // a POM read as written can still carry a placeholder, which names no one
            final String organizationName = organization.getName();
            name = organizationName != null && organizationName.contains("${") ? null : organizationName;
            url = webUrl(organization.getUrl());
        }
        // the scm is inherited field by field, so its url counts only where the POM declares the url itself
        final Scm declaredScm = declared.getScm();
        final Scm scm = values.getScm();
        if (url == null && declaredScm != null && declaredScm.getUrl() != null && scm != null) {
            url = webUrl(scm.getUrl());
        }
        return url == null ? null : new ComponentCreator(name, url);
    }

    /**
     * The url as a reference to it is written, or null when it is no web address: a page is what the guideline accepts
     * in place of an email address, and a value such as {@code N/A}, or one left with a placeholder, names no one.
     */
    private static @Nullable String webUrl(@Nullable final String url) {
        if (url == null) {
            return null;
        }
        try {
            final URI uri = new URI(url.trim());
            final String scheme = uri.getScheme();
            return "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) ? uri.toString() : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /**
     * Reads a POM and creates a MavenProject from it. The POM is read strictly, so that an error page served in its
     * place is rejected instead of being read as an empty model; a POM with elements Maven does not know is rejected
     * with it.
     *
     * @param file
     *            the file object of the POM to read
     * @return a MavenProject
     */
    static MavenProject readPom(final File file) {
        try {
            final MavenXpp3Reader mavenreader = new MavenXpp3Reader();
            try (final Reader reader = ReaderFactory.newXmlReader(file)) {
                final Model model = mavenreader.read(reader);
                return new MavenProject(model);
            }
        } catch (XmlPullParserException | IOException e) {
            throw new IllegalStateException("An error occurred attempting to read POM", e);
        }
    }

    /**
     * Reads a POM and creates a MavenProject from it.
     *
     * @param in
     *            the inputstream to read from
     * @return a MavenProject
     */
    @Nullable static MavenProject readPom(final InputStream in) {
        try {
            final MavenXpp3Reader mavenreader = new MavenXpp3Reader();
            try (final Reader reader = ReaderFactory.newXmlReader(in)) {
                final Model model = mavenreader.read(reader);
                return new MavenProject(model);
            }
        } catch (XmlPullParserException | IOException e) {
            // logger.error("An error occurred attempting to read POM", e);
        }
        return null;
    }

    /**
     * Resolves the Effective POM of a dependency, including what it inherits from its parents and imports. The POM is
     * handed to Maven as a model source rather than as a project's POM file, so that Maven builds it the way it builds
     * a dependency's POM: interpolated against its own properties and a few platform expressions only, without the
     * build machine's directories or properties, and without profiles activated by files on that machine.
     *
     * @param pomFile
     *            the dependency pomFile
     * @param gradleProject
     *            the current gradle project which gets used as the base resolver
     * @param onPomRead
     *            receives every parent and imported POM file resolved while building the model
     * @return the outcome of building the model, carrying the Effective POM along with the raw POM
     */
    static ModelBuildingResult resolveEffectivePom(
            final File pomFile, final Project gradleProject, final Consumer<File> onPomRead) {
        // force the parent POMs and BOMs to be resolved
        final ModelResolver modelResolver = new GradleAssistedMavenModelResolverImpl(gradleProject, onPomRead);
        final ModelBuildingRequest req = new DefaultModelBuildingRequest();
        req.setModelResolver(modelResolver);
        req.setModelSource(new FileModelSource(pomFile));
        req.getSystemProperties().putAll(System.getProperties());
        req.setValidationLevel(ModelBuildingRequest.VALIDATION_LEVEL_MINIMAL);

        // execute the model building request
        final DefaultModelBuilderFactory factory = new DefaultModelBuilderFactory();
        final DefaultModelBuilder builder = factory.newInstance();
        try {
            return builder.build(req);
        } catch (ModelBuildingException e) {
            throw new IllegalStateException("An error occurred attempting to resolve effective POM", e);
        }
    }

    /**
     * Returns true for any artifact type which will positively have a POM that
     * describes the artifact.
     *
     * @param artifact
     *            the artifact
     * @return true if artifact will have a POM, false if not
     */
    boolean isDescribedArtifact(final Artifact artifact) {
        return artifact.getType().equalsIgnoreCase("jar");
    }

    /**
     * Returns true for any artifact type which will positively have a POM that
     * describes the artifact.
     *
     * @param artifact
     *            the artifact
     * @return true if artifact will have a POM, false if not
     */
    static boolean isDescribedArtifact(final ResolvedArtifact artifact) {
        return artifact.getType().equalsIgnoreCase("jar");
    }

    boolean isModified(final @Nullable ResolvedArtifact artifact) {
        // todo: compare hashes + GAV with what the artifact says against Maven Central
        // to determine if component has been modified.
        return false;
    }
}

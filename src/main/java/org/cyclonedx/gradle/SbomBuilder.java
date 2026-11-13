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

import com.github.packageurl.MalformedPackageURLException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.cyclonedx.Format;
import org.cyclonedx.Version;
import org.cyclonedx.gradle.model.ComponentComparator;
import org.cyclonedx.gradle.model.DependencyComparator;
import org.cyclonedx.gradle.model.SbomComponent;
import org.cyclonedx.gradle.model.SbomComponentId;
import org.cyclonedx.gradle.model.SbomGraph;
import org.cyclonedx.gradle.model.SbomMetaData;
import org.cyclonedx.gradle.model.SchemaVersion;
import org.cyclonedx.gradle.model.SchemaVersionMapper;
import org.cyclonedx.gradle.utils.ComponentFileUtils;
import org.cyclonedx.gradle.utils.CyclonedxUtils;
import org.cyclonedx.gradle.utils.DependencyUtils;
import org.cyclonedx.gradle.utils.EnvironmentUtils;
import org.cyclonedx.gradle.utils.ExternalReferencesUtil;
import org.cyclonedx.gradle.utils.HashUtils;
import org.cyclonedx.gradle.utils.TimestampUtils;
import org.cyclonedx.model.Bom;
import org.cyclonedx.model.Component;
import org.cyclonedx.model.Dependency;
import org.cyclonedx.model.ExternalReference;
import org.cyclonedx.model.Hash;
import org.cyclonedx.model.LicenseChoice;
import org.cyclonedx.model.Metadata;
import org.cyclonedx.model.OrganizationalContact;
import org.cyclonedx.model.OrganizationalEntity;
import org.cyclonedx.model.Property;
import org.cyclonedx.model.Tool;
import org.cyclonedx.model.metadata.ToolInformation;
import org.cyclonedx.model.organization.PostalAddress;
import org.cyclonedx.util.BomUtils;
import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.jspecify.annotations.Nullable;

/**
 * Generates the CycloneDX Bom from the aggregated dependency graph taking into account the provided
 * user configuration (componentName, includeBomSerialNumber,...)
 */
class SbomBuilder<T extends BaseCyclonedxTask> {

    private static final Logger LOGGER = Logging.getLogger(SbomBuilder.class);
    private final Map<File, List<Hash>> artifactHashes;
    private final List<Hash.Algorithm> hashAlgorithms;
    private final MavenHelper mavenHelper;
    private final Version version;
    private final SchemaVersion schemaVersion;
    private final T task;
    private final @Nullable Date timestamp;

    SbomBuilder(final T task) {
        this.version = task.getSchemaVersion().get();
        this.schemaVersion = SchemaVersionMapper.from(this.version);
        this.artifactHashes = new HashMap<>();
        this.hashAlgorithms = HashUtils.selectAlgorithms(this.version);
        this.mavenHelper = new MavenHelper(task.getIncludeLicenseText().get());
        this.task = task;
        // read up front, so that a bad value fails the task before any document is built or merged
        this.timestamp = task.getTimestamp().isPresent()
                ? parseTimestamp(task.getTimestamp().get())
                : null;
        if (this.timestamp != null && !schemaVersion.hasMetadata()) {
            LOGGER.warn(
                    "{} Task '{}' sets a timestamp, but CycloneDX {} has no metadata to hold it, so the document"
                            + " carries no timestamp. Use schema version 1.2 or later to write it.",
                    LOG_PREFIX,
                    task.getPath(),
                    version.getVersionString());
        }
    }

    /**
     * Builds the CycloneDX Bom from the aggregated dependency graph. The document has no serial number yet: that is
     * assigned by {@link #assignSerialNumber(Bom)} once the document is complete.
     *
     * @param graph the aggregated dependency graph
     *
     * @return the CycloneDX Bom
     */
    Bom buildBom(final SbomGraph graph) {
        LOGGER.info("{} Creating BOM", LOG_PREFIX);
        if (task.getIncludeBsiFields().get() && !schemaVersion.usesManufacturer()) {
            LOGGER.warn(
                    "{} includeBsiFields is set, but CycloneDX {} has no component manufacturer, so the component"
                            + " creators are left out of the document; use schema 1.6 or later to write them",
                    LOG_PREFIX,
                    version.getVersionString());
        }
        final Set<Dependency> dependencies = new TreeSet<>(new DependencyComparator());
        final Set<Component> components = new TreeSet<>(new ComponentComparator());

        graph.getGraph().forEach((componentId, adjacentComponentIds) -> {
            addDependency(dependencies, adjacentComponentIds);
            addComponent(components, adjacentComponentIds, graph.getRootComponent());
        });

        final Bom bom = new Bom();
        bom.setMetadata(buildMetadata(graph.getRootComponent()));
        bom.setComponents(new ArrayList<>(components));
        bom.setDependencies(new ArrayList<>(dependencies));
        return bom;
    }

    /**
     * Gives the complete document its serial number, if the task includes one. With a supplied timestamp the serial
     * is a name-based UUID over the document's JSON form without a serial number, or its XML form for a schema
     * version that has no JSON, so that it names the content and the same document gets the same serial; otherwise
     * it is random, as the specification prefers. Called once nothing else changes the document, which for an
     * aggregate is after the merge.
     *
     * @param bom the complete document
     */
    void assignSerialNumber(final Bom bom) {
        if (!task.getIncludeBomSerialNumber().get()) {
            return;
        }
        if (timestamp != null) {
            bom.setSerialNumber(null);
            final String content = version.getFormats().contains(Format.JSON)
                    ? CyclonedxUtils.toJsonString(version, bom)
                    : CyclonedxUtils.toXmlString(version, bom);
            bom.setSerialNumber("urn:uuid:" + UUID.nameUUIDFromBytes(content.getBytes(StandardCharsets.UTF_8)));
        } else {
            bom.setSerialNumber("urn:uuid:" + UUID.randomUUID());
        }
    }

    private Metadata buildMetadata(final SbomComponent rootComponent) {
        final Metadata metadata = new Metadata();
        if (timestamp != null) {
            metadata.setTimestamp(timestamp);
        }
        try {
            metadata.setComponent(buildFinilizedRootComponent(rootComponent));
        } catch (MalformedPackageURLException e) {
            LOGGER.warn(
                    "{} Error constructing packageUrl for parent component {}. Skipping...",
                    LOG_PREFIX,
                    rootComponent.getId().getName(),
                    e);
        }
        if (task.getLicenseChoice().isPresent()) {
            metadata.setLicenses(task.getLicenseChoice().get());
        }

        final OrganizationalEntity organizationalEntity = configuredOrganizationalEntity();
        if (organizationalEntity != null) {
            if (schemaVersion.usesManufacturer()) {
                metadata.setManufacturer(organizationalEntity);
            } else {
                metadata.setManufacture(organizationalEntity);
            }
        }

        final List<Component> generatorComponents = buildGeneratorComponents();
        if (!generatorComponents.isEmpty()) {
            // if schema version is 1.5 or higher use tools instead of tool
            if (schemaVersion.usesToolInformation()) {
                final ToolInformation tool = new ToolInformation();
                tool.setComponents(generatorComponents);
                metadata.setToolChoice(tool);
            } else {
                generatorComponents.forEach(component -> metadata.addTool(toLegacyTool(component)));
            }
        }

        return metadata;
    }

    /**
     * Describes the tools that produced the BOM: this plugin when its properties are on the classpath, and the
     * Gradle runtime that executed the task.
     *
     * @return the components to report as generators
     */
    private List<Component> buildGeneratorComponents() {
        final List<Component> components = new ArrayList<>();
        final Properties pluginProperties = readPluginProperties();
        if (!pluginProperties.isEmpty()) {
            components.add(buildGeneratorComponent(
                    pluginProperties.getProperty("vendor"),
                    pluginProperties.getProperty("name"),
                    pluginProperties.getProperty("version")));
        }
        components.add(buildGeneratorComponent("Gradle", "Gradle", task.getGradleVersion()));
        return components;
    }

    private static Component buildGeneratorComponent(
            final @Nullable String author, final String name, final @Nullable String version) {
        final Component component = new Component();
        component.setType(Component.Type.APPLICATION);
        component.setAuthor(author);
        component.setName(name);
        component.setVersion(version);
        return component;
    }

    private static Tool toLegacyTool(final Component component) {
        final Tool tool = new Tool();
        tool.setVendor(component.getAuthor());
        tool.setName(component.getName());
        tool.setVersion(component.getVersion());
        return tool;
    }

    private Date parseTimestamp(final String text) {
        try {
            return TimestampUtils.parse(text);
        } catch (IllegalArgumentException e) {
            throw new GradleException("Invalid timestamp on task '" + task.getPath() + "': " + e.getMessage(), e);
        }
    }

    private Component buildFinilizedRootComponent(final SbomComponent rootComponent)
            throws MalformedPackageURLException {
        final Component component = toComponent(rootComponent, null, resolveProjectType());
        component.setProperties(null);
        if (task.getIncludeBsiFields().get()) {
            if (task.getComponentFileName().isPresent()) {
                component.setProperties(
                        ComponentFileUtils.describe(task.getComponentFileName().get()));
            }
            final OrganizationalEntity organizationalEntity = configuredOrganizationalEntity();
            component.setManufacturer(organizationalEntity != null ? withoutBomRefs(organizationalEntity) : null);
        }
        component.setGroup(task.getComponentGroup().get());
        component.setName(task.getComponentName().get());
        component.setVersion(task.getComponentVersion().get());
        if (task.getComponentDescription().isPresent()) {
            component.setDescription(task.getComponentDescription().get());
        }
        addBuildSystemMetaData(component);
        if (task.getExternalReferences().isPresent()) {
            task.getExternalReferences().get().forEach(component::addExternalReference);
        }
        ExternalReferencesUtil.complementByEnvironment(component);
        return component;
    }

    private void addBuildSystemMetaData(final Component component) {
        if (task.getIncludeBuildSystem().get()) {
            String url;
            if (task.getBuildSystemEnvironmentVariable().isPresent()) {
                url = EnvironmentUtils.getBuildURI(
                        task.getBuildSystemEnvironmentVariable().get());
            } else {
                url = EnvironmentUtils.getBuildURI();
            }
            if (url != null) {
                ExternalReference buildRef = new ExternalReference();
                buildRef.setType(ExternalReference.Type.BUILD_SYSTEM);
                buildRef.setUrl(url);
                component.addExternalReference(buildRef);
            }
        }
    }

    private void addDependency(final Set<Dependency> dependencies, final SbomComponent component) {
        final Dependency dependency;
        try {
            dependency = toDependency(component.getId());
        } catch (MalformedPackageURLException e) {
            LOGGER.warn(
                    "{} Error constructing packageUrl for component {}. Skipping...",
                    LOG_PREFIX,
                    component.getId().getName(),
                    e);
            return;
        }
        // the graph holds them in hash order; the document lists them by ref so that it reads the same every time
        final Set<Dependency> dependsOn = new TreeSet<>(new DependencyComparator());
        component.getDependencyComponents().forEach(dependencyComponent -> {
            try {
                dependsOn.add(toDependency(dependencyComponent));
            } catch (MalformedPackageURLException e) {
                LOGGER.warn(
                        "{} Error constructing packageUrl for component dependency {}. Skipping...",
                        LOG_PREFIX,
                        dependencyComponent.getName(),
                        e);
            }
        });
        dependsOn.forEach(dependency::addDependency);
        dependencies.add(dependency);
    }

    private Dependency toDependency(final SbomComponentId componentId) throws MalformedPackageURLException {

        final String ref = DependencyUtils.generatePackageUrl(componentId);
        return new Dependency(ref);
    }

    private void addComponent(
            final Set<Component> components, final SbomComponent component, final SbomComponent rootComponent) {
        if (component.equals(rootComponent)) {
            return;
        }
        final File artifactFile = component.getArtifactFile().orElse(null);
        try {
            components.add(toComponent(component, artifactFile, Component.Type.LIBRARY));
        } catch (MalformedPackageURLException e) {
            LOGGER.warn(
                    "{} Error constructing packageUrl for component {}. Skipping...",
                    LOG_PREFIX,
                    component.getId().getName(),
                    e);
        }
    }

    private Component toComponent(
            final SbomComponent component, final @Nullable File artifactFile, final Component.Type type)
            throws MalformedPackageURLException {

        final String packageUrl = DependencyUtils.generatePackageUrl(component.getId());

        final Component resultComponent = new Component();
        resultComponent.setGroup(component.getId().getGroup());
        resultComponent.setName(component.getId().getName());
        resultComponent.setVersion(component.getId().getVersion());
        resultComponent.setType(type);
        resultComponent.setPurl(packageUrl);
        resultComponent.setProperties(buildProperties(component));
        resultComponent.setModified(mavenHelper.isModified(null));
        resultComponent.setBomRef(packageUrl);

        component.getSbomMetaData().ifPresent(metaData -> {
            resultComponent.setDescription(metaData.getDescription());
            resultComponent.setPublisher(metaData.getPublisher());
            metaData.getExternalReferences().forEach(resultComponent::addExternalReference);
        });

        if (!component.getLicenses().isEmpty()) {
            LicenseChoice licenseChoice = mavenHelper.resolveMavenLicenses(component.getLicenses());
            resultComponent.setLicenses(licenseChoice);
        }

        LOGGER.debug("{} Calculating hashes", LOG_PREFIX);
        if (artifactFile != null) {
            resultComponent.setHashes(calculateHashes(artifactFile));
        }

        if (task.getIncludeBsiFields().get()) {
            if (artifactFile != null) {
                resultComponent.getProperties().addAll(ComponentFileUtils.describe(artifactFile));
            }
            resultComponent.setManufacturer(creatorOf(component));
        }

        return resultComponent;
    }

    /**
     * The Component Creator of a resolved module as BSI TR-03183-2 asks for it (ADR 0014): the organization URL its POM
     * declares or inherits, else its scm URL, with the organization's name when there is one. Both URLs are already on
     * the component as the {@code website} and {@code vcs} references. Null when nothing names the creator, and for a
     * project, which has no POM: the organizational entity the task configures names the main component only, so that
     * it never reaches code of another build or organization.
     */
    private @Nullable OrganizationalEntity creatorOf(final SbomComponent component) {
        final SbomMetaData metaData = component.getSbomMetaData().orElse(null);
        if (metaData == null) {
            return null;
        }
        final String url = referenceUrl(metaData, ExternalReference.Type.WEBSITE);
        final String creatorUrl = url != null ? url : referenceUrl(metaData, ExternalReference.Type.VCS);
        if (creatorUrl == null) {
            return null;
        }
        final OrganizationalEntity creator = new OrganizationalEntity();
        creator.setName(metaData.getPublisher());
        creator.setUrls(Collections.singletonList(creatorUrl));
        return creator;
    }

    private static @Nullable String referenceUrl(final SbomMetaData metaData, final ExternalReference.Type type) {
        return metaData.getExternalReferences().stream()
                .filter(reference -> type.equals(reference.getType()))
                .map(ExternalReference::getUrl)
                .filter(url -> url != null && !url.isEmpty())
                .findFirst()
                .orElse(null);
    }

    /** The organizational entity the task configures, or null when none is set or it is empty. */
    private @Nullable OrganizationalEntity configuredOrganizationalEntity() {
        if (!task.getOrganizationalEntity().isPresent()) {
            return null;
        }
        final OrganizationalEntity entity = task.getOrganizationalEntity().get();
        return new OrganizationalEntity().equals(entity) ? null : entity;
    }

    /**
     * A copy of the entity without the bom-refs that it, its address and its contacts may carry. The configured entity
     * is written as {@code metadata.manufacturer} as well, and a bom-ref must be unique in the document. Core offers no
     * copy, so every field is copied here; a test fails when Core adds one.
     */
    static OrganizationalEntity withoutBomRefs(final OrganizationalEntity entity) {
        final OrganizationalEntity copy = new OrganizationalEntity();
        copy.setName(entity.getName());
        final List<String> urls = entity.getUrls();
        if (urls != null) {
            copy.setUrls(new ArrayList<>(urls));
        }
        final PostalAddress address = entity.getAddress();
        if (address != null) {
            final PostalAddress addressCopy = new PostalAddress();
            addressCopy.setCountry(address.getCountry());
            addressCopy.setRegion(address.getRegion());
            addressCopy.setLocality(address.getLocality());
            addressCopy.setPostOfficeBoxNumber(address.getPostOfficeBoxNumber());
            addressCopy.setPostalCode(address.getPostalCode());
            addressCopy.setStreetAddress(address.getStreetAddress());
            copy.setAddress(addressCopy);
        }
        final List<OrganizationalContact> contacts = entity.getContacts();
        if (contacts != null) {
            final List<OrganizationalContact> contactCopies = new ArrayList<>();
            for (final OrganizationalContact contact : contacts) {
                final OrganizationalContact contactCopy = new OrganizationalContact();
                contactCopy.setName(contact.getName());
                contactCopy.setEmail(contact.getEmail());
                contactCopy.setPhone(contact.getPhone());
                contactCopies.add(contactCopy);
            }
            copy.setContacts(contactCopies);
        }
        return copy;
    }

    private List<Property> buildProperties(final SbomComponent component) {
        final Property isTestProperty = buildIsTestProperty(component);
        final List<Property> resultProperties = new ArrayList<>();
        resultProperties.add(isTestProperty);
        // Absent metadata and unreadable metadata produce the same empty component, so the document
        // records which of the two it was, and only when the lookup failed
        component.getUnresolvedMetadata().ifPresent(unresolved -> {
            final Property property = new Property();
            property.setName("cdx:maven:package:metadata-unresolved");
            property.setValue(unresolved.getValue());
            resultProperties.add(property);
        });

        return resultProperties;
    }

    private Property buildIsTestProperty(final SbomComponent component) {

        boolean isTestComponent =
                component.getInScopeConfigurations().stream().allMatch(v -> isTestConfiguration(v.getConfigName()));

        Property property = new Property();
        property.setName("cdx:maven:package:test");
        property.setValue(Boolean.toString(isTestComponent));
        return property;
    }

    private boolean isTestConfiguration(final String configName) {
        return getTestConfigsPatterns().stream().anyMatch(configName::matches);
    }

    private List<String> getTestConfigsPatterns() {
        if (task instanceof CyclonedxDirectTask) {
            return ((CyclonedxDirectTask) task).getTestConfigs().get();
        }
        return Collections.singletonList("^test.*");
    }

    private List<Hash> calculateHashes(final File artifactFile) {
        return artifactHashes.computeIfAbsent(artifactFile, f -> {
            try {
                return BomUtils.calculateHashes(f, version, hashAlgorithms);
            } catch (IOException e) {
                LOGGER.error("{} Error encountered calculating hashes", LOG_PREFIX, e);
            }
            return Collections.emptyList();
        });
    }

    private Component.Type resolveProjectType() {
        for (final Component.Type type : Component.Type.values()) {
            if (type.equals(task.getProjectType().get())) {
                return type;
            }
        }
        LOGGER.warn("{} Invalid project type. Defaulting to 'library'", LOG_PREFIX);
        LOGGER.warn("{} Valid types are:", LOG_PREFIX);
        for (final Component.Type type : Component.Type.values()) {
            LOGGER.warn("{} {}", LOG_PREFIX, type.getTypeName());
        }
        return Component.Type.LIBRARY;
    }

    private Properties readPluginProperties() {

        final Properties props = new Properties();
        try (final InputStream inputStream = this.getClass().getResourceAsStream("plugin.properties")) {
            if (inputStream == null) {
                LOGGER.info("{} plugin.properties is not found on the classpath", LOG_PREFIX);
            } else {
                props.load(inputStream);
            }
        } catch (Exception e) {
            LOGGER.warn("{} Error whilst loading plugin.properties", LOG_PREFIX, e);
        }
        return props;
    }
}

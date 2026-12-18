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
import java.util.*;
import java.util.stream.Collectors;
import org.cyclonedx.exception.ParseException;
import org.cyclonedx.gradle.model.SbomComponent;
import org.cyclonedx.gradle.model.SbomComponentId;
import org.cyclonedx.gradle.model.SbomGraph;
import org.cyclonedx.gradle.utils.CyclonedxUtils;
import org.cyclonedx.model.Bom;
import org.cyclonedx.model.BomReference;
import org.cyclonedx.model.Component;
import org.cyclonedx.model.Dependency;
import org.cyclonedx.model.Property;
import org.cyclonedx.parsers.BomParserFactory;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.*;

@CacheableTask
public abstract class CyclonedxAggregateTask extends BaseCyclonedxTask {

    private static final Logger LOGGER = Logging.getLogger(CyclonedxAggregateTask.class);

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    abstract ConfigurableFileCollection getInputSboms();

    protected final Provider<String> getProjectPath =
            getProject().getProviders().provider(() -> getProject().getPath());

    @TaskAction
    public void aggregate() throws Exception {
        logParameters();
        final SbomBuilder<CyclonedxAggregateTask> builder = new SbomBuilder<>(this);
        final Bom merged = mergeAll(builder, getInputSboms().getFiles());
        builder.assignSerialNumber(merged);
        LOGGER.info("{} Writing BOM", LOG_PREFIX);
        if (getJsonOutput().isPresent()) {
            CyclonedxUtils.writeJsonBom(
                    getSchemaVersion().get(),
                    merged,
                    getJsonOutput().getAsFile().get());
        }
        if (getXmlOutput().isPresent()) {
            CyclonedxUtils.writeXmlBom(
                    getSchemaVersion().get(), merged, getXmlOutput().getAsFile().get());
        }
    }

    private Bom mergeAll(final SbomBuilder<CyclonedxAggregateTask> builder, final Set<File> files)
            throws ParseException {
        LOGGER.info("{} Received files: {}", LOG_PREFIX, files);
        final Bom aggregateBom = getRootProjectBom(builder);
        final Map<String, Component> componentsByBomRef = new TreeMap<>();
        final Map<String, Set<String>> dependenciesByBomRef = new TreeMap<>();

        checkForMissingInputSboms(files);

        for (final File subProjectBomFile : files) {
            final Bom subProjectBom =
                    BomParserFactory.createParser(subProjectBomFile).parse(subProjectBomFile);
            // merge components of all BOMs
            if (!aggregateBom
                    .getMetadata()
                    .getComponent()
                    .getBomRef()
                    .equals(subProjectBom.getMetadata().getComponent().getBomRef())) {
                // if the root project BOM main component is not the same as the sub-project BOM main component,
                // add the sub-project main component to the map
                // to avoid duplicating the root project component
                LOGGER.info(
                        "{} Adding sub-project component:[{}] {}",
                        LOG_PREFIX,
                        aggregateBom.getMetadata().getComponent().getBomRef(),
                        subProjectBom.getMetadata().getComponent().getBomRef());
                // A project's own Direct SBOM is the authority on that project (ADR 0002), so its main component
                // replaces the bare reference another project's document may already have contributed for it,
                // whichever document came first. How the project is used, test or not, is known to the documents
                // that depend on it, so their properties are kept on it.
                final Component mainComponent = subProjectBom.getMetadata().getComponent();
                final Component earlierView = componentsByBomRef.put(mainComponent.getBomRef(), mainComponent);
                if (earlierView != null) {
                    addMissingProperties(mainComponent, earlierView);
                }
            }
            if (subProjectBom.getComponents() == null) {
                continue; // no components in this BOM
            }
            for (final Component component : subProjectBom.getComponents()) {
                // the first document to describe a dependency wins, later ones only add what it did not state
                final Component existing = componentsByBomRef.putIfAbsent(component.getBomRef(), component);
                if (existing != null) {
                    addMissingProperties(existing, component);
                }
            }
            // merge dependencies of all BOMs
            if (subProjectBom.getDependencies() == null) {
                continue; // no dependencies in this BOM
            }
            for (final Dependency dependency : subProjectBom.getDependencies()) {
                final String bomRef = dependency.getRef();
                if (dependency.getDependencies() == null || bomRef == null) {
                    continue;
                }
                dependenciesByBomRef.compute(bomRef, (key, existingDeps) -> {
                    final List<String> nextLevelDeps = dependency.getDependencies().stream()
                            .map(BomReference::getRef)
                            .filter(ref -> !ref.equals(key))
                            .collect(Collectors.toList());
                    if (existingDeps == null) {
                        return new TreeSet<>(nextLevelDeps);
                    } else {
                        existingDeps.addAll(nextLevelDeps);
                        return existingDeps;
                    }
                });
            }
        }
        aggregateBom.setComponents(new ArrayList<>(componentsByBomRef.values()));
        aggregateBom.setDependencies(dependenciesByBomRef.entrySet().stream()
                .map(entry -> {
                    final Dependency dependency = new Dependency(entry.getKey());
                    dependency.setDependencies(
                            entry.getValue().stream().map(Dependency::new).collect(Collectors.toList()));
                    return dependency;
                })
                .collect(Collectors.toList()));
        return aggregateBom;
    }

    /**
     * Adds to {@code target} every property of {@code source} whose name it does not carry yet, so that a property is
     * taken from the first document that states it and a document that states none does not erase it.
     */
    private static void addMissingProperties(final Component target, final Component source) {
        if (source.getProperties() == null) {
            return;
        }
        final List<Property> properties =
                target.getProperties() == null ? new ArrayList<>() : new ArrayList<>(target.getProperties());
        for (final Property property : source.getProperties()) {
            if (properties.stream().noneMatch(present -> Objects.equals(present.getName(), property.getName()))) {
                properties.add(property);
            }
        }
        if (!properties.isEmpty()) {
            target.setProperties(properties);
        }
    }

    private void checkForMissingInputSboms(final Set<File> files) {
        final List<File> missing = new ArrayList<>();
        for (final File file : files) {
            if (!file.exists()) {
                missing.add(file);
            }
        }
        if (!missing.isEmpty()) {
            StringBuilder message = new StringBuilder();
            message.append(" The following input SBOMs of task '")
                    .append(getPath())
                    .append("' do not exist:\n\n");
            for (final File file : missing) {
                message.append("  - ").append(file.getPath()).append("\n");
            }
            message.append("\nAn input SBOM is missing when its producing task was skipped at execution time so the"
                    + " SBOM was never generated. If the omission is intended, disable the producing task using"
                    + " `enabled = false` to exclude its project from the aggregation.");
            throw new GradleException(message.toString());
        }
    }

    private Bom getRootProjectBom(final SbomBuilder<CyclonedxAggregateTask> builder) {
        final SbomComponent updatedRootComponent = new SbomComponent.Builder()
                .withId(new SbomComponentId(
                        getComponentGroup().get(),
                        getComponentName().get(),
                        getComponentVersion().get(),
                        null,
                        getProjectPath.get()))
                .build();
        return builder.buildBom(new SbomGraph(Collections.emptyMap(), updatedRootComponent));
    }

    private void logParameters() {
        if (LOGGER.isInfoEnabled()) {
            LOGGER.info("CycloneDX Aggregate: Parameters");
            LOGGER.info("------------------------------------------------------------------------");
            LOGGER.info("schemaVersion             : {}", getSchemaVersion().get());
            LOGGER.info(
                    "includeLicenseText        : {}", getIncludeLicenseText().get());
            LOGGER.info(
                    "includeBomSerialNumber    : {}",
                    getIncludeBomSerialNumber().get());
            LOGGER.info("timestamp                 : {}", getTimestamp().getOrNull());
            LOGGER.info("jsonOutput                : {}", getJsonOutput().getOrNull());
            LOGGER.info("xmlOutput                 : {}", getXmlOutput().getOrNull());
            LOGGER.info("componentGroup            : {}", getComponentGroup().get());
            LOGGER.info("componentName             : {}", getComponentName().get());
            LOGGER.info("componentVersion          : {}", getComponentVersion().get());
            LOGGER.info(
                    "componentDescription      : {}", getComponentDescription().getOrNull());
            LOGGER.info("projectType               : {}", getProjectType().get());
            LOGGER.info("includeBsiFields          : {}", getIncludeBsiFields().get());
            LOGGER.info("componentFileName         : {}", getComponentFileName().getOrNull());
            LOGGER.info("------------------------------------------------------------------------");
        }
    }
}

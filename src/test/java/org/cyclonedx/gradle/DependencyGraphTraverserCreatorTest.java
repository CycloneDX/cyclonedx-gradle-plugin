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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.apache.maven.model.Model;
import org.apache.maven.model.Scm;
import org.apache.maven.project.MavenProject;
import org.cyclonedx.gradle.model.ComponentCreator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * A module's creator comes from the POM embedded in its artifact first, the order its references are read in, and from
 * the POM in the repository when the embedded one names none.
 */
class DependencyGraphTraverserCreatorTest {

    private static final ComponentCreator FROM_REPOSITORY = new ComponentCreator(null, "https://git.example.org/repo");

    @Test
    void theEmbeddedPomComesFirst() {
        final ComponentCreator creator =
                DependencyGraphTraverser.declaredCreator(repository(), embedded("https://git.example.org/embedded"));

        assertNotNull(creator);
        assertEquals("https://git.example.org/embedded", creator.getUrl());
    }

    @Test
    void theRepositoryPomNamesTheCreatorWhenTheEmbeddedOneNamesNone() {
        assertSame(FROM_REPOSITORY, DependencyGraphTraverser.declaredCreator(repository(), embedded(null)));
        assertSame(
                FROM_REPOSITORY,
                DependencyGraphTraverser.declaredCreator(
                        repository(), embedded("https://git.example.org/${project.artifactId}")));
        assertSame(FROM_REPOSITORY, DependencyGraphTraverser.declaredCreator(repository(), null));
    }

    @Test
    void noPomNamesNoCreator() {
        assertNull(DependencyGraphTraverser.declaredCreator(
                MavenMetadata.of(new MavenProject(new Model()), null), embedded(null)));
    }

    private static MavenMetadata repository() {
        return MavenMetadata.of(new MavenProject(new Model()), FROM_REPOSITORY);
    }

    private static MavenProject embedded(final @Nullable String scmUrl) {
        final Model model = new Model();
        if (scmUrl != null) {
            final Scm scm = new Scm();
            scm.setUrl(scmUrl);
            model.setScm(scm);
        }
        return new MavenProject(model);
    }
}

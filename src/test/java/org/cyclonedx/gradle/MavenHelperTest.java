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

import java.util.Collections;
import org.apache.maven.model.License;
import org.apache.maven.model.Model;
import org.apache.maven.model.Organization;
import org.apache.maven.model.Scm;
import org.cyclonedx.gradle.model.ComponentCreator;
import org.cyclonedx.model.LicenseChoice;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class MavenHelperTest {

    @Test
    void retainsExpressionOnlyLicenseFromJavaxAnnotationApiPom() {
        final License pomLicense = new License();
        pomLicense.setName("CDDL + GPLv2 with classpath exception");

        final LicenseChoice result = new MavenHelper(false).resolveMavenLicenses(Collections.singletonList(pomLicense));

        assertNotNull(result);
        assertNotNull(result.getExpression());
    }

    @Test
    void creatorIsTheOrganizationThePomDeclaresWithItsValueFromTheEffectivePom() {
        final Model declared = model("Example Org", "https://${host}", "https://git.example.org/x");
        final Model effective = model("Example Org", "https://example.org", "https://git.example.org/x");

        final ComponentCreator creator = MavenHelper.declaredCreator(declared, effective);

        assertNotNull(creator);
        assertEquals("Example Org", creator.getName());
        assertEquals("https://example.org", creator.getUrl());
    }

    @Test
    void creatorFallsBackToTheScmUrlWhenTheDeclaredOrganizationHasNone() {
        // Maven inherits no field of an organization a POM declares, so its url stays absent
        final Model declared = model("Example Org", null, "https://git.example.org/x");
        final Model effective = model("Example Org", null, "https://git.example.org/x");

        final ComponentCreator creator = MavenHelper.declaredCreator(declared, effective);

        assertNotNull(creator);
        assertEquals("Example Org", creator.getName());
        assertEquals("https://git.example.org/x", creator.getUrl());
    }

    @Test
    void creatorIsAbsentWhenThePomOnlyInheritsItsOrganizationAndScm() {
        final Model declared = model(null, null, null);
        final Model effective = model("Parent Org", "https://parent.example.org", "https://git.example.org/parent/x");

        assertNull(MavenHelper.declaredCreator(declared, effective));
    }

    @Test
    void creatorLeavesAnInheritedOrganizationNameOut() {
        final Model declared = model(null, null, "https://git.example.org/x");
        final Model effective = model("Parent Org", "https://parent.example.org", "https://git.example.org/x");

        final ComponentCreator creator = MavenHelper.declaredCreator(declared, effective);

        assertNotNull(creator);
        assertNull(creator.getName());
        assertEquals("https://git.example.org/x", creator.getUrl());
    }

    @Test
    void creatorLeavesAnInheritedScmUrlOut() {
        // the scm is inherited field by field: declaring a connection does not declare the url
        final Model declared = model(null, null, null);
        final Scm declaredScm = new Scm();
        declaredScm.setConnection("scm:git:https://git.example.org/x.git");
        declared.setScm(declaredScm);
        final Model effective = model(null, null, "https://git.example.org/parent/x");

        assertNull(MavenHelper.declaredCreator(declared, effective));
    }

    @Test
    void creatorLeavesAUrlThatIsNoWebAddressOutAndTrimsOne() {
        for (final String url : new String[] {
            "https://git.example.org/${project.artifactId}", "N/A", "TBD", "git@github.com:acme/x.git", "mailto:a@b.c"
        }) {
            final Model model = model(null, null, url);
            assertNull(MavenHelper.declaredCreator(model, model), url);
        }

        final Model padded = model("Example Org", "  https://example.org  ", null);
        final ComponentCreator creator = MavenHelper.declaredCreator(padded, padded);
        assertNotNull(creator);
        assertEquals("https://example.org", creator.getUrl());
    }

    @Test
    void creatorLeavesANameWithAPlaceholderOut() {
        final Model written = model("${organization.name}", "https://acme.example", null);

        final ComponentCreator creator = MavenHelper.declaredCreator(written, written);

        assertNotNull(creator);
        assertNull(creator.getName());
        assertEquals("https://acme.example", creator.getUrl());
    }

    private static Model model(
            final @Nullable String organizationName,
            final @Nullable String organizationUrl,
            final @Nullable String scmUrl) {
        final Model model = new Model();
        if (organizationName != null || organizationUrl != null) {
            final Organization organization = new Organization();
            organization.setName(organizationName);
            organization.setUrl(organizationUrl);
            model.setOrganization(organization);
        }
        if (scmUrl != null) {
            final Scm scm = new Scm();
            scm.setUrl(scmUrl);
            model.setScm(scm);
        }
        return model;
    }
}

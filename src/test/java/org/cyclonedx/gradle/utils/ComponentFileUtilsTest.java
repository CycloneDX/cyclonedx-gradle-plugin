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
package org.cyclonedx.gradle.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.cyclonedx.model.Property;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComponentFileUtilsTest {

    @TempDir
    Path tempDir;

    @Test
    void javaArchivesWithCodeAreExecutableStructuredArchives() throws IOException {
        assertJavaArchive("lib-1.0.jar", "executable", "META-INF/MANIFEST.MF", "com/example/Lib.class");
        assertJavaArchive("LIB-1.0.JAR", "executable", "com/example/Lib.class");
        assertJavaArchive("native-1.0.jar", "executable", "META-INF/native/libnative.so");
        assertJavaArchive("native-1.0-osx.jar", "executable", "META-INF/native/libnative.jnilib");
    }

    @Test
    void javaArchivesWithCodeInANestedJavaArchiveAreExecutable() throws IOException {
        final byte[] lib = zip(entry("META-INF/MANIFEST.MF"), entry("com/example/Lib.class"));
        assertNestedJavaArchive("app-1.0.war", "executable", entry("WEB-INF/lib/lib-1.0.jar", lib));
        assertNestedJavaArchive("lib-1.0.aar", "executable", entry("AndroidManifest.xml"), entry("classes.jar", lib));
        assertNestedJavaArchive(
                "app-1.0.ear", "executable", entry("app-1.0.war", zip(entry("WEB-INF/lib/lib-1.0.jar", lib))));
        assertNestedJavaArchive(
                "app-2.0.war",
                "executable",
                entry("WEB-INF/lib/broken-1.0.jar", "not a zip file".getBytes(StandardCharsets.UTF_8)),
                entry("WEB-INF/lib/lib-1.0.jar", lib));
    }

    @Test
    void aNestedJavaArchiveThatCannotBeReadDoesNotHideTheOnesNextToIt() throws IOException {
        final byte[] lib = zip(entry("com/example/Lib.class"));
        // random bytes do not compress, so cutting the archive in half cuts into the data of its entry
        final byte[] data = new byte[64 * 1024];
        new Random(42).nextBytes(data);
        final byte[] whole = zip(entry("config/data.properties", data));
        final byte[] truncated = Arrays.copyOf(whole, whole.length / 2);
        final byte[] war = zip(entry("WEB-INF/lib/a-broken-1.0.jar", truncated), entry("WEB-INF/lib/lib-1.0.jar", lib));

        assertNestedJavaArchive("app-1.0.ear", "executable", entry("app-1.0.war", war));
    }

    @Test
    void javaArchivesWithoutCodeInTheirNestedJavaArchivesGetNoExecutableFlag() throws IOException {
        final byte[] resources = zip(entry("META-INF/MANIFEST.MF"), entry("config/app.properties"));
        assertNestedJavaArchive("resources-1.0.war", null, entry("WEB-INF/lib/resources-1.0.jar", resources));
        assertNestedJavaArchive("resources-1.0.aar", null, entry("AndroidManifest.xml"), entry("classes.jar", zip()));
        assertNestedJavaArchive(
                "broken-1.0.war",
                null,
                entry("WEB-INF/lib/broken-1.0.jar", "not a zip file".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void javaArchivesNestedDeeperThanAnEarHoldingAWarHoldingAJarAreNotRead() throws IOException {
        final byte[] tooDeep = zip(entry("inner-1.0.jar", zip(entry("com/example/Lib.class"))));
        assertNestedJavaArchive(
                "deep-1.0.ear", null, entry("app-1.0.war", zip(entry("WEB-INF/lib/lib-1.0.jar", tooDeep))));
    }

    @Test
    void javaArchivesWithoutRecognizedCodeGetNoExecutableFlag() throws IOException {
        assertJavaArchive("resources-1.0.jar", null, "META-INF/MANIFEST.MF", "config/app.properties");
        assertJavaArchive("declarations-1.0.jar", null, "module-info.class", "com/example/package-info.class");
        assertJavaArchive("windows-1.0.jar", null, "META-INF\\versions\\9\\module-info.class");
        assertJavaArchive("webjar-1.0.jar", null, "META-INF/resources/webjars/lib/1.0/lib.js");
        assertJavaArchive("empty-1.0.jar", null);
    }

    @Test
    void javaArchivesThatCannotBeReadGetNoExecutableFlag() throws IOException {
        final File file = tempDir.resolve("broken-1.0.jar").toFile();
        Files.write(file.toPath(), "not a zip file".getBytes(StandardCharsets.UTF_8));

        assertJavaArchiveFlags(file, null);
    }

    @Test
    void javaArchivesWithEntryNamesThatAreNotUtf8AreReadOnEveryJavaVersion() throws IOException {
        assertLatin1JavaArchive("latin1-code-1.0.jar", "executable", "com/example/Lib.class", "config/fäil.properties");
        assertLatin1JavaArchive(
                "latin1-code-last-1.0.jar", "executable", "config/fäil.properties", "com/example/Lib.class");
        assertLatin1JavaArchive("latin1-resources-1.0.jar", null, "config/fäil.properties");
    }

    private void assertLatin1JavaArchive(final String name, final @Nullable String executable, final String... entries)
            throws IOException {
        final File file = tempDir.resolve(name).toFile();
        try (ZipOutputStream zip =
                new ZipOutputStream(Files.newOutputStream(file.toPath()), StandardCharsets.ISO_8859_1)) {
            for (final String entry : entries) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.closeEntry();
            }
        }

        assertJavaArchiveFlags(file, executable);
    }

    @Test
    void javaArchivesKnownByNameGetNoExecutableFlag() {
        for (final String name : new String[] {"lib-1.0.jar", "app-1.0.war", "app-1.0.ear", "lib-1.0.aar"}) {
            final Map<String, String> properties = describe(ComponentFileUtils.describe(name));
            assertEquals(name, properties.get("bsi:component:filename"), name);
            assertEquals("archive", properties.get("bsi:component:archive"), name);
            assertEquals("structured", properties.get("bsi:component:structured"), name);
            assertEquals(3, properties.size(), name);
        }
    }

    @Test
    void generalArchivesAreNonExecutableStructuredArchives() {
        for (final String name :
                new String[] {"dist-1.0.zip", "dist-1.0.tar", "dist-1.0.tar.gz", "dist-1.0.tgz", "dist-1.0.7z"}) {
            final Map<String, String> properties = describe(ComponentFileUtils.describe(name));
            assertEquals(name, properties.get("bsi:component:filename"), name);
            assertEquals("non-executable", properties.get("bsi:component:executable"), name);
            assertEquals("archive", properties.get("bsi:component:archive"), name);
            assertEquals("structured", properties.get("bsi:component:structured"), name);
            assertEquals(4, properties.size(), name);
        }
    }

    @Test
    void sharedLibrariesAreExecutableUnstructuredFiles() {
        for (final String name : new String[] {"lib-1.0.so", "lib-1.0.dll", "lib-1.0.dylib", "lib-1.0.jnilib"}) {
            final Map<String, String> properties = describe(ComponentFileUtils.describe(name));
            assertEquals(name, properties.get("bsi:component:filename"), name);
            assertEquals("executable", properties.get("bsi:component:executable"), name);
            assertEquals("no archive", properties.get("bsi:component:archive"), name);
            assertEquals("unstructured", properties.get("bsi:component:structured"), name);
            assertEquals(4, properties.size(), name);
        }
    }

    @Test
    void otherFilesGetTheirNameAndNoFlags() {
        for (final String name : new String[] {"data-1.0.json", "lib-1.0.klib", "archive-1.0.gz", "README"}) {
            final Map<String, String> properties = describe(ComponentFileUtils.describe(name));
            assertEquals(name, properties.get("bsi:component:filename"), name);
            assertEquals(1, properties.size(), name);
        }
    }

    private void assertJavaArchive(final String name, final @Nullable String executable, final String... entries)
            throws IOException {
        final File file = tempDir.resolve(name).toFile();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            for (final String entry : entries) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.closeEntry();
            }
        }

        assertJavaArchiveFlags(file, executable);
    }

    private void assertNestedJavaArchive(final String name, final @Nullable String executable, final Entry... entries)
            throws IOException {
        final File file = tempDir.resolve(name).toFile();
        Files.write(file.toPath(), zip(entries));

        assertJavaArchiveFlags(file, executable);
    }

    private static Entry entry(final String name) {
        return new Entry(name, new byte[0]);
    }

    private static Entry entry(final String name, final byte[] content) {
        return new Entry(name, content);
    }

    private static byte[] zip(final Entry... entries) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (final Entry entry : entries) {
                zip.putNextEntry(new ZipEntry(entry.name));
                zip.write(entry.content);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static final class Entry {

        private final String name;
        private final byte[] content;

        private Entry(final String name, final byte[] content) {
            this.name = name;
            this.content = content;
        }
    }

    private static void assertJavaArchiveFlags(final File file, final @Nullable String executable) {
        final String name = file.getName();
        final Map<String, String> properties = describe(ComponentFileUtils.describe(file));

        assertEquals(name, properties.get("bsi:component:filename"), name);
        assertEquals(executable, properties.get("bsi:component:executable"), name);
        assertEquals("archive", properties.get("bsi:component:archive"), name);
        assertEquals("structured", properties.get("bsi:component:structured"), name);
        assertEquals(executable == null ? 3 : 4, properties.size(), name);
    }

    private static Map<String, String> describe(final List<Property> description) {
        final Map<String, String> properties = new LinkedHashMap<>();
        for (final Property property : description) {
            properties.put(property.getName(), property.getValue());
        }
        return properties;
    }
}

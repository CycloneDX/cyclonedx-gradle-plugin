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

import static org.cyclonedx.gradle.CyclonedxPlugin.LOG_PREFIX;

import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import org.cyclonedx.model.Property;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.jspecify.annotations.Nullable;

/**
 * Describes a Component File in the terms of BSI TR-03183-2, section 5.2.2: its file name and, where they can be
 * established, whether it is executable, an archive and structured (sections 8.1.4 to 8.1.7). The property names and
 * values are those of the BSI property taxonomy for CycloneDX. See ADR 0014.
 */
public final class ComponentFileUtils {

    private static final Logger LOGGER = Logging.getLogger(ComponentFileUtils.class);

    public static final String FILENAME = "bsi:component:filename";
    public static final String EXECUTABLE = "bsi:component:executable";
    public static final String ARCHIVE = "bsi:component:archive";
    public static final String STRUCTURED = "bsi:component:structured";

    /**
     * Zip-format archives that the JVM, a servlet container or Android loads as a unit. Whether one is executable
     * depends on what it contains: a jar may hold resources or metadata only, or code in a form not recognized here.
     */
    private static final List<String> JAVA_ARCHIVES = Arrays.asList(".jar", ".war", ".ear", ".aar");

    /**
     * The archive formats section 8.1.6 of the guideline names as structured. Table 7 classifies such a package as not
     * executable: the archive file itself is not run, whatever it contains.
     */
    private static final List<String> GENERAL_ARCHIVES = Arrays.asList(".zip", ".tar", ".tar.gz", ".tgz", ".7z");

    /**
     * Shared libraries, which section 8.1.4 names as executable; a binary carries no metadata of what it was linked
     * from, so section 8.1.6 makes it unstructured, and it is no archive. {@code .jnilib} is a JNI library for macOS.
     */
    private static final List<String> SHARED_LIBRARIES = Arrays.asList(".so", ".dll", ".dylib", ".jnilib");

    /** Class files that hold declarations only, no code a runtime executes. */
    private static final List<String> DECLARATION_CLASSES = Arrays.asList("module-info.class", "package-info.class");

    private ComponentFileUtils() {}

    /**
     * The properties describing a resolved file: always its name, and the three flags where they can be established. A
     * format outside the table gets no flags rather than a default, since a wrong flag is worse than a missing one and
     * the guideline omits what cannot be established (section 3.2.1). A Java archive is executable when it contains
     * code (section 3.2.6), a class file or a shared library, itself or in a Java archive nested in it. Finding none
     * establishes nothing, since code comes in more forms, such as scripts, so such an archive gets no executable flag.
     *
     * @param file the resolved file of the component
     * @return the properties, the file name first
     */
    public static List<Property> describe(final File file) {
        return describe(file.getName(), file);
    }

    /**
     * The properties describing a file known by its name only, such as the main component's, which the task does not
     * read. A Java archive gets no executable flag here, since only its contents tell.
     *
     * @param fileName the file name of the component, not its path
     * @return the properties, the file name first
     */
    public static List<Property> describe(final String fileName) {
        return describe(fileName, null);
    }

    private static List<Property> describe(final String fileName, final @Nullable File file) {
        final List<Property> properties = new ArrayList<>();
        properties.add(property(FILENAME, fileName));
        final String lowerCaseName = fileName.toLowerCase(Locale.ROOT);
        if (endsWithAny(lowerCaseName, JAVA_ARCHIVES)) {
            if (file != null && containsCode(file)) {
                properties.add(property(EXECUTABLE, "executable"));
            }
            properties.add(property(ARCHIVE, "archive"));
            properties.add(property(STRUCTURED, "structured"));
        } else if (endsWithAny(lowerCaseName, GENERAL_ARCHIVES)) {
            properties.add(property(EXECUTABLE, "non-executable"));
            properties.add(property(ARCHIVE, "archive"));
            properties.add(property(STRUCTURED, "structured"));
        } else if (endsWithAny(lowerCaseName, SHARED_LIBRARIES)) {
            properties.add(property(EXECUTABLE, "executable"));
            properties.add(property(ARCHIVE, "no archive"));
            properties.add(property(STRUCTURED, "unstructured"));
        }
        return properties;
    }

    /**
     * Whether the archive contains code, false as well when it cannot be read as a zip file. Its list of entries is
     * read first, which costs less than hashing the file and settles an archive with code of its own. Only when that
     * finds none are the Java archives nested in it read, as streams, which means decompressing them.
     */
    private static boolean containsCode(final File archive) {
        final List<ZipEntry> nestedArchives = new ArrayList<>();
        // ISO-8859-1 decodes any byte, so a name not written in UTF-8 neither fails the read nor hides the entries
        // around it, on every Java version. The suffixes compared are ASCII, and a name flagged as UTF-8 is still
        // read as UTF-8
        try (ZipFile zipFile = new ZipFile(archive, StandardCharsets.ISO_8859_1)) {
            final Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                final ZipEntry entry = entries.nextElement();
                final String name = baseName(entry.getName());
                if (isCode(name)) {
                    return true;
                }
                if (isJavaArchive(name)) {
                    nestedArchives.add(entry);
                }
            }
            for (final ZipEntry nestedArchive : nestedArchives) {
                if (nestedArchiveContainsCode(zipFile, nestedArchive, archive.getName())) {
                    return true;
                }
            }
            return false;
        } catch (IOException | IllegalArgumentException e) {
            // Java 8 reports a malformed entry name as an IllegalArgumentException, later versions as an IOException
            LOGGER.warn(
                    "{} {} cannot be read as an archive, so whether it is executable is left out: {}",
                    LOG_PREFIX,
                    archive.getName(),
                    e.toString());
            return false;
        }
    }

    /**
     * Whether a Java archive nested in the archive contains code, false as well when it cannot be read. It is read as a
     * stream, entry by entry in the order it holds them, and so is each Java archive nested in it, for code of its own:
     * the nesting read ends at a jar in a WAR in an EAR. Reading stops at the first code found.
     */
    private static boolean nestedArchiveContainsCode(
            final ZipFile zipFile, final ZipEntry nestedArchive, final String archiveName) {
        final String location = nestedArchive.getName() + " in " + archiveName;
        try (ZipInputStream nested = open(zipFile.getInputStream(nestedArchive))) {
            for (ZipEntry entry = nested.getNextEntry(); entry != null; entry = nested.getNextEntry()) {
                final String name = baseName(entry.getName());
                if (isCode(name)
                        || (isJavaArchive(name)
                                && innerArchiveContainsCode(nested, entry.getName() + " in " + location))) {
                    return true;
                }
            }
            return false;
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.warn(
                    "{} {} cannot be read as an archive, so it is not looked into: {}",
                    LOG_PREFIX,
                    location,
                    e.toString());
            return false;
        }
    }

    /**
     * Whether the Java archive at the current entry of the stream holds code of its own, false as well when it cannot
     * be read, so that the archives next to it are still read. The stream goes on after the inner one is closed.
     */
    private static boolean innerArchiveContainsCode(final ZipInputStream nested, final String location) {
        try (ZipInputStream inner = open(new KeepOpenInputStream(nested))) {
            for (ZipEntry entry = inner.getNextEntry(); entry != null; entry = inner.getNextEntry()) {
                if (isCode(baseName(entry.getName()))) {
                    return true;
                }
            }
            return false;
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.warn(
                    "{} {} cannot be read as an archive, so it is not looked into: {}",
                    LOG_PREFIX,
                    location,
                    e.toString());
            return false;
        }
    }

    private static ZipInputStream open(final InputStream input) {
        return new ZipInputStream(input, StandardCharsets.ISO_8859_1);
    }

    /** A stream whose close leaves the stream it reads from open. */
    private static final class KeepOpenInputStream extends FilterInputStream {

        KeepOpenInputStream(final InputStream input) {
            super(input);
        }

        @Override
        public void close() {}
    }

    /** The lower-case name of an entry without its directories. */
    private static String baseName(final String entryName) {
        // a zip written on Windows may separate directories with backslashes
        final int lastSeparator = Math.max(entryName.lastIndexOf('/'), entryName.lastIndexOf('\\'));
        return entryName.substring(lastSeparator + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean isCode(final String baseName) {
        if (baseName.endsWith(".class")) {
            return !DECLARATION_CLASSES.contains(baseName);
        }
        return endsWithAny(baseName, SHARED_LIBRARIES);
    }

    private static boolean isJavaArchive(final String baseName) {
        return endsWithAny(baseName, JAVA_ARCHIVES);
    }

    private static boolean endsWithAny(final String name, final List<String> suffixes) {
        for (final String suffix : suffixes) {
            if (name.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private static Property property(final String name, final String value) {
        final Property property = new Property();
        property.setName(name);
        property.setValue(value);
        return property;
    }
}

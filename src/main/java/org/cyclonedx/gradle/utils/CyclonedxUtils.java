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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.cyclonedx.Version;
import org.cyclonedx.exception.ParseException;
import org.cyclonedx.generators.BomGeneratorFactory;
import org.cyclonedx.generators.json.BomJsonGenerator;
import org.cyclonedx.generators.xml.BomXmlGenerator;
import org.cyclonedx.model.Bom;
import org.cyclonedx.parsers.JsonParser;
import org.cyclonedx.parsers.Parser;
import org.cyclonedx.parsers.XmlParser;
import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;

public class CyclonedxUtils {

    private static final Logger LOGGER = Logging.getLogger(CyclonedxUtils.class);
    public static final Version DEFAULT_SCHEMA_VERSION = Version.VERSION_16;

    /**
     * Resolves the CycloneDX schema the mojo has been requested to use.
     *
     * @param version the CycloneDX schema version to resolve
     * @return the CycloneDX schema to use
     */
    public static Version schemaVersion(String version) {
        switch (version) {
            case "1.0":
                return Version.VERSION_10;
            case "1.1":
                return Version.VERSION_11;
            case "1.2":
                return Version.VERSION_12;
            case "1.3":
                return Version.VERSION_13;
            case "1.4":
                return Version.VERSION_14;
            case "1.5":
                return Version.VERSION_15;
            case "1.6":
                return Version.VERSION_16;
            case "1.7":
                return Version.VERSION_17;
            default:
                return DEFAULT_SCHEMA_VERSION;
        }
    }

    /**
     * The JSON form of a document under a schema version, as it would be written.
     *
     * @param schemaVersion the schema version to serialize for
     * @param bom the document
     * @return the JSON text
     */
    public static String toJsonString(final Version schemaVersion, final Bom bom) {
        final BomJsonGenerator bomGenerator = BomGeneratorFactory.createJson(schemaVersion, bom);
        try {
            return bomGenerator.toJsonString();
        } catch (Exception e) {
            throw new GradleException("Error serializing bom to json", e);
        }
    }

    /**
     * The XML form of a document under a schema version, as it would be written.
     *
     * @param schemaVersion the schema version to serialize for
     * @param bom the document
     * @return the XML text
     */
    public static String toXmlString(final Version schemaVersion, final Bom bom) {
        final BomXmlGenerator bomGenerator = BomGeneratorFactory.createXml(schemaVersion, bom);
        try {
            return bomGenerator.toXmlString();
        } catch (Exception e) {
            throw new GradleException("Error serializing bom to xml", e);
        }
    }

    public static void writeJsonBom(final Version schemaVersion, final Bom bom, final File destination) {
        final String bomString = toJsonString(schemaVersion, bom);
        try {
            writeString(destination, bomString);
            LOGGER.info("{} Json BOM saved at {}", LOG_PREFIX, destination);
        } catch (IOException e) {
            throw new GradleException("Error writing json bom file", e);
        }

        validateBom(new JsonParser(), schemaVersion, destination);
    }

    public static void writeXmlBom(final Version schemaVersion, final Bom bom, final File destination) {
        final String bomString = toXmlString(schemaVersion, bom);
        try {
            writeString(destination, bomString);
            LOGGER.info("{} XML BOM saved at {}", LOG_PREFIX, destination);
        } catch (IOException e) {
            throw new GradleException("Error writing xml bom file", e);
        }

        validateBom(new XmlParser(), schemaVersion, destination);
    }

    private static void validateBom(final Parser bomParser, final Version schemaVersion, final File destination) {
        try {
            final List<ParseException> exceptions = bomParser.validate(destination, schemaVersion);
            if (!exceptions.isEmpty()) {
                throw exceptions.get(0);
            }
        } catch (Exception e) {
            throw new GradleException("Error whilst validating XML BOM", e);
        }
    }

    /**
     * Writes the serialized BOM to its destination, replacing any existing content. The destination's parent
     * directory is created by Gradle as part of preparing the task's declared output.
     *
     * @param destination the file to write to
     * @param content the serialized BOM
     * @throws IOException if the file cannot be written
     */
    private static void writeString(final File destination, final String content) throws IOException {
        Files.write(destination.toPath(), content.getBytes(StandardCharsets.UTF_8));
    }
}

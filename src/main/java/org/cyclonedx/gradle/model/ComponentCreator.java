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
package org.cyclonedx.gradle.model;

import java.io.Serializable;
import org.jspecify.annotations.Nullable;

/**
 * The Component Creator of a resolved module as its own POM declares it: the organization URL, else the scm URL, with
 * the organization's name when the POM declares one. See ADR 0014.
 */
public final class ComponentCreator implements Serializable {

    @Nullable private final String name;

    private final String url;

    public ComponentCreator(@Nullable final String name, final String url) {
        this.name = name;
        this.url = url;
    }

    @Nullable public String getName() {
        return name;
    }

    public String getUrl() {
        return url;
    }
}

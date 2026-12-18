# CycloneDX Gradle Plugin

[![Build Status](https://github.com/CycloneDX/cyclonedx-gradle-plugin/workflows/Build%20CI/badge.svg)](https://github.com/CycloneDX/cyclonedx-gradle-plugin/actions?workflow=Build+CI)
[![Gradle Plugin](https://img.shields.io/maven-metadata/v?label=Gradle%20Plugin&metadataUrl=https%3A%2F%2Fplugins.gradle.org%2Fm2%2Forg%2Fcyclonedx%2Fbom%2Forg.cyclonedx.bom.gradle.plugin%2Fmaven-metadata.xml)](https://plugins.gradle.org/plugin/org.cyclonedx.bom)
[![License](https://img.shields.io/badge/license-Apache%202.0-brightgreen.svg)](LICENSE)

The CycloneDX Gradle plugin generates CycloneDX Software Bill of Materials (SBOM) documents from Gradle's resolved
dependency graphs. It records the components and relationships Gradle selected after conflict resolution,
substitution, constraints, and transitive dependency resolution.

Apply the plugin to the root project to generate:

- a **Direct SBOM** for the root project and each subproject; and
- one **Aggregate SBOM** that combines the enabled Direct SBOMs for the build.

The plugin writes both JSON and XML by default and supports configuration cache, parallel execution, Gradle
up-to-date checks, and the build cache.

> [!NOTE]
> This README documents the code on the current branch. For an installed release, use the README from that release's
> Git tag.

## Contents

- [Requirements](#requirements)
- [Quick start](#quick-start)
- [Choose an SBOM](#choose-an-sbom)
- [Configure the tasks](#configure-the-tasks)
  - [Configure every Direct SBOM](#configure-every-direct-sbom)
  - [Select configurations](#select-configurations)
  - [Fail on unresolved dependencies](#fail-on-unresolved-dependencies)
  - [Exclude a project from aggregation](#exclude-a-project-from-aggregation)
  - [Configure output files](#configure-output-files)
  - [Add a CI build reference](#add-a-ci-build-reference)
- [Configuration reference](#configuration-reference)
- [Advanced recipes](#advanced-recipes)
  - [Set component and organizational metadata](#set-component-and-organizational-metadata)
  - [Produce reproducible output](#produce-reproducible-output)
  - [Write the BSI TR-03183-2 component fields](#write-the-bsi-tr-03183-2-component-fields)
  - [Apply the plugin from an initialization script](#apply-the-plugin-from-an-initialization-script)
- [Using SBOMs with SLSA provenance](#using-sboms-with-slsa-provenance)
- [Compatibility history](#compatibility-history)
- [Community and contributing](#community-and-contributing)
- [License](#license)

## Requirements

| Requirement | Plugin 3.x |
|-------------|------------|
| Gradle | 8.4 or newer |
| Build JVM | Java 8 or newer; support for versions before Java 17 is deprecated |
| CycloneDX schema | 1.6 by default; 1.7 can be selected with `schemaVersion` |
| Output formats | JSON and XML |

The JVM that can run a particular build also depends on the
[Gradle Java compatibility matrix](https://docs.gradle.org/current/userguide/compatibility.html). The plugin is tested
on Java 8, 11, 17, 21, and 25.

## Quick start

Apply the plugin to the root project. The version shown here matches the version declared by this branch.

**Kotlin DSL (`build.gradle.kts`):**

```kotlin
plugins {
    id("org.cyclonedx.bom") version "3.6.1"
}
```

**Groovy DSL (`build.gradle`):**

```groovy
plugins {
    id 'org.cyclonedx.bom' version '3.6.1'
}
```

Generate the Aggregate SBOM:

```shell
./gradlew cyclonedxBom
```

The task also generates the Direct SBOMs it consumes. With the default configuration, the outputs are:

```text
build/reports/cyclonedx/bom.json          # Aggregate SBOM
build/reports/cyclonedx/bom.xml
build/reports/cyclonedx-direct/bom.json   # Root project's Direct SBOM
build/reports/cyclonedx-direct/bom.xml
<subproject>/build/reports/cyclonedx-direct/bom.json
<subproject>/build/reports/cyclonedx-direct/bom.xml
```

## Choose an SBOM

| Task | Use it when | Default output |
|------|-------------|----------------|
| `cyclonedxBom` | You need one Aggregate SBOM for the build. This is the recommended starting point. | `build/reports/cyclonedx/bom.{json,xml}` |
| `cyclonedxDirectBom` | You need the Direct SBOM for each project or for one specific project. | `<project>/build/reports/cyclonedx-direct/bom.{json,xml}` |

In plugin 3.x, applying the plugin to a project registers `cyclonedxDirectBom` on that project and its subprojects.
It registers `cyclonedxBom` only on the project where the plugin is applied. Applying the plugin to the root project
therefore makes the Aggregate SBOM cover the root project and all contributing subprojects.

Generate every Direct SBOM without creating the Aggregate SBOM:

```shell
./gradlew cyclonedxDirectBom
```

Generate one subproject's Direct SBOM:

```shell
./gradlew :subproject:cyclonedxDirectBom
```

An Aggregate SBOM is composed from the Direct SBOMs of projects whose `cyclonedxDirectBom` tasks are enabled. If an
expected Direct SBOM is missing, aggregation fails instead of silently producing an incomplete document.

## Configure the tasks

Configuration belongs directly to `cyclonedxDirectBom` and `cyclonedxBom`; the plugin does not add an extension.
Configure a Direct SBOM in the project it describes, and configure the Aggregate SBOM in the project where the plugin
is applied. Values are not copied between the tasks. For example, set `schemaVersion` on both when Direct and Aggregate
SBOMs should use the same non-default schema.

### Configure Direct SBOMs in a multi-project build

Configure each Direct SBOM in the project it describes. For example, in `subproject/build.gradle.kts`:

**Kotlin DSL:**

```kotlin
import org.cyclonedx.gradle.CyclonedxDirectTask
import org.cyclonedx.model.Component

tasks.named<CyclonedxDirectTask>("cyclonedxDirectBom") {
    projectType = Component.Type.APPLICATION
    includeLicenseText = true
}
```

Or in `subproject/build.gradle`:

```groovy
import org.cyclonedx.gradle.CyclonedxDirectTask
import org.cyclonedx.model.Component

tasks.named('cyclonedxDirectBom', CyclonedxDirectTask) {
    projectType = Component.Type.APPLICATION
    includeLicenseText = true
}
```

When many projects share settings, put this configuration in a
[convention plugin](https://docs.gradle.org/current/userguide/implementing_gradle_plugins_convention.html) and apply
it explicitly to those projects. This avoids the cross-project coupling created by `allprojects` and `subprojects`.

In the current 3.x plugin, `allprojects` remains available as a concise compatibility shortcut because applying the
plugin to the root project registers a `cyclonedxDirectBom` task in every project:

**Kotlin DSL:**

```kotlin
allprojects {
    tasks.named<CyclonedxDirectTask>("cyclonedxDirectBom") {
        includeLicenseText = true
    }
}
```

**Groovy DSL:**

```groovy
allprojects {
    tasks.named('cyclonedxDirectBom', CyclonedxDirectTask) {
        includeLicenseText = true
    }
}
```

This shortcut is not compatible with Gradle's Isolated Projects model. Configure the Aggregate SBOM separately
because it exists only in the project where the plugin was applied.

### Select configurations

By default, a Direct SBOM scans every resolvable project configuration. `includeConfigs` and `skipConfigs` contain
regular expressions matched against the whole configuration name, as with Java's `String.matches`. An empty
`includeConfigs` includes every resolvable configuration; a matching `skipConfigs` entry always excludes a
configuration.

`testConfigs` does not select dependencies. It controls the `cdx:maven:package:test` label on components that are
already in the Direct SBOM. A component is marked as test only when every configuration that contributed it matches a
`testConfigs` pattern.

**Kotlin DSL:**

```kotlin
tasks.cyclonedxDirectBom {
    includeConfigs = listOf("runtimeClasspath", "compileClasspath")
    skipConfigs = listOf("(?i).*test.*")
    testConfigs = listOf("(?i).*test.*")
}
```

**Groovy DSL:**

```groovy
tasks.cyclonedxDirectBom {
    includeConfigs = ['runtimeClasspath', 'compileClasspath']
    skipConfigs = ['(?i).*test.*']
    testConfigs = ['(?i).*test.*']
}
```

Set `testConfigs` to an empty list when no configuration should be classified as a Test Configuration.

### Fail on unresolved dependencies

A Direct SBOM is produced leniently. A dependency Gradle could not resolve is absent from the document, and a module
whose artifact could not be fetched is listed as a `pom` component without hashes; each is logged as a warning
whenever the task runs. In a full build the compile task fails on the same dependency first; in a job where the SBOM
task is the only consumer of a configuration, the build is green and the document is wrong. Set
`failOnUnresolvedDependencies` to make the task fail instead, naming every dependency and artifact that did not
resolve with Gradle's message, the reason it reported and the configurations it occurred in.

**Kotlin DSL:**

```kotlin
tasks.cyclonedxDirectBom {
    failOnUnresolvedDependencies = true
}
```

**Groovy DSL:**

```groovy
tasks.cyclonedxDirectBom {
    failOnUnresolvedDependencies = true
}
```

The property belongs to each Direct SBOM task. In a multi-project build set it in every project, as described in
[Configure Direct SBOMs in a multi-project build](#configure-direct-sboms-in-a-multi-project-build); set on the root
project alone, a subproject whose dependency stops resolving stays lenient and the Aggregate SBOM is built from its
incomplete document.

Three things to know. A component whose POM is missing or unreadable is not an unresolved dependency: it is reported
on the component with `cdx:maven:package:metadata-unresolved` and never fails the task, and a configuration that is
not meant to resolve belongs in `skipConfigs`. Whichever way a run of `cyclonedxDirectBom` ends, it deletes the
Direct SBOM of an earlier run first, so a failed task leaves no stale document; an Aggregate SBOM of an earlier run
is not touched, because `cyclonedxBom` does not run when a Direct SBOM failed, so publish SBOMs from successful
builds only. The configuration cache replays the resolution it stored, a failure as much as a healthy result after a
repository lost a module, and Gradle remembers a missing artifact in its dependency cache; run with
`--refresh-dependencies` to make either notice a change. The reasoning behind these choices is in
[ADR 0011](docs/adr/0011-let-a-build-opt-into-failing-on-unresolved-dependencies.md).

### Exclude a project from aggregation

Disable its Direct SBOM task in that project's build script. For example, in `test-utils/build.gradle.kts`:

```kotlin
tasks.cyclonedxDirectBom {
    enabled = false
}
```

Or in `test-utils/build.gradle`:

```groovy
tasks.cyclonedxDirectBom {
    enabled = false
}
```

Use `enabled = false` rather than an execution-time condition such as `onlyIf`. A task skipped only at execution time
is still an expected producer, so `cyclonedxBom` fails when its output is missing.

### Configure output files

Both tasks write JSON and XML by default. Assign a different file to move or rename an output. Clear an output's
convention to disable that format. The explicit `RegularFile` cast keeps the example compatible with Gradle 8.4.

**Kotlin DSL:**

```kotlin
import org.cyclonedx.gradle.CyclonedxDirectTask
import org.gradle.api.file.RegularFile

allprojects {
    tasks.named<CyclonedxDirectTask>("cyclonedxDirectBom") {
        jsonOutput = layout.buildDirectory.file("reports/sbom/${project.name}-bom.json")
        xmlOutput.convention(null as RegularFile?)
    }
}

tasks.cyclonedxBom {
    jsonOutput = layout.buildDirectory.file("reports/sbom/bom.json")
    xmlOutput.convention(null as RegularFile?)
}
```

**Groovy DSL:**

```groovy
import org.cyclonedx.gradle.CyclonedxDirectTask
import org.gradle.api.file.RegularFile

allprojects {
    tasks.named('cyclonedxDirectBom', CyclonedxDirectTask) {
        jsonOutput = layout.buildDirectory.file("reports/sbom/${project.name}-bom.json")
        xmlOutput.convention((RegularFile) null)
    }
}

tasks.cyclonedxBom {
    jsonOutput = layout.buildDirectory.file('reports/sbom/bom.json')
    xmlOutput.convention((RegularFile) null)
}
```

### Add a CI build reference

When `includeBuildSystem` is `true`, the plugin automatically detects build URLs from GitHub Actions, GitLab CI,
Jenkins, CircleCI, Travis CI, and Drone. Set `buildSystemEnvironmentVariable` to use another environment variable or
to construct a URL from several variables.

Every variable in a template must exist and have a non-blank value; otherwise no build-system reference is added.

**Kotlin DSL:**

```kotlin
tasks.cyclonedxDirectBom {
    buildSystemEnvironmentVariable = "\${CI_SERVER_URL}/jobs/\${CI_JOB_ID}"
}
```

**Groovy DSL:**

```groovy
tasks.cyclonedxDirectBom {
    buildSystemEnvironmentVariable = '${CI_SERVER_URL}/jobs/${CI_JOB_ID}'
}
```

To read one variable directly, set the property to its name, for example `"BUILD_URL"` in Kotlin or `'BUILD_URL'` in
Groovy.

## Configuration reference

### Properties shared by both tasks

| Property | Type | Default | Description |
|----------|------|---------|-------------|
| `componentGroup` | `String` | Project group | Group of the document's main component. |
| `componentName` | `String` | Project name | Name of the document's main component. |
| `componentVersion` | `String` | Project version | Version of the document's main component. |
| `componentDescription` | `String` | Not set | Description of the document's main component. |
| `projectType` | `Component.Type` | `LIBRARY` | CycloneDX type of the main component. Kotlin requires an enum value such as `Component.Type.APPLICATION`; Groovy also accepts a type name such as `'application'`. |
| `schemaVersion` | `Version` | `VERSION_16` | CycloneDX schema used for serialization. Set `Version.VERSION_17` to opt in to CycloneDX 1.7. |
| `includeBomSerialNumber` | `Boolean` | `true` | Add a `urn:uuid:` serial number: random, or derived from the document's content when `timestamp` is set. |
| `timestamp` | `String` | Not set | `metadata.timestamp` as an ISO 8601 date-time with an offset or as seconds since the epoch. Setting it makes the output reproducible; see [Produce reproducible output](#produce-reproducible-output). Not set means the time of generation. Schema 1.0 and 1.1 have no metadata, so their documents carry no timestamp. |
| `includeLicenseText` | `Boolean` | `false` | Include complete license text when it can be resolved. |
| `includeBuildSystem` | `Boolean` | `true` | Add a `BUILD_SYSTEM` external reference when the build URL can be detected. |
| `buildSystemEnvironmentVariable` | `String` | Not set | Environment-variable name or `${NAME}` template used instead of automatic CI detection. |
| `organizationalEntity` | `OrganizationalEntity` | Not set | Manufacturer or organizational metadata for the SBOM. |
| `licenseChoice` | `LicenseChoice` | Not set | License information placed in the SBOM metadata. |
| `externalReferences` | `List<ExternalReference>` | Not set | External references added to the main component. A VCS reference is detected from CI or the Git remote when one was not supplied. |
| `includeBsiFields` | `Boolean` | `false` | Write the component data fields of BSI TR-03183-2 the plugin can derive: each component's file name and flags as `bsi:component:*` properties, and the creator of each resolved module and of the main component as `manufacturer`. See [Write the BSI TR-03183-2 component fields](#write-the-bsi-tr-03183-2-component-fields). |
| `componentFileName` | `String` | `jar` archive file name on `cyclonedxDirectBom` when `includeBsiFields` is `true`, the `java` plugin is applied and the `jar` task is enabled, otherwise not set | File name of the main component, written as `bsi:component:filename` when `includeBsiFields` is `true`. Not a path. |
| `jsonOutput` | `RegularFileProperty` | Task-specific `bom.json` | JSON output. Clear its convention to disable JSON. |
| `xmlOutput` | `RegularFileProperty` | Task-specific `bom.xml` | XML output. Clear its convention to disable XML. |

### Properties specific to `cyclonedxDirectBom`

| Property | Type | Default | Description |
|----------|------|---------|-------------|
| `includeConfigs` | `List<String>` | `[]` | Full-match regular expressions for configurations to scan. Empty means every resolvable configuration. |
| `skipConfigs` | `List<String>` | `[]` | Full-match regular expressions for configurations to exclude. Exclusion takes precedence over inclusion. |
| `testConfigs` | `List<String>` | `["^test.*"]` | Full-match regular expressions that classify Test Configurations for `cdx:maven:package:test`. Empty means no configuration is a Test Configuration. |
| `includeMetadataResolution` | `Boolean` | `true` | Resolve additional dependency metadata such as descriptions, publishers, external references, and licenses. Values a component inherits from a parent POM count, since its effective POM is read; the description is only ever the component's own. |
| `includeBuildEnvironment` | `Boolean` | `false` | Also scan resolvable buildscript configurations. The include and skip patterns apply to them too. |
| `failOnUnresolvedDependencies` | `Boolean` | `false` | Fail the task when a dependency or artifact of a scanned configuration did not resolve, instead of writing a document that omits it. Unresolved metadata never fails the task. |

`cyclonedxBom` has no additional user-configurable properties.

## Advanced recipes

### Set component and organizational metadata

These properties use types from `cyclonedx-core-java`, which is exposed by the plugin.

**Kotlin DSL:**

```kotlin
import org.cyclonedx.Version
import org.cyclonedx.model.Component
import org.cyclonedx.model.ExternalReference
import org.cyclonedx.model.License
import org.cyclonedx.model.LicenseChoice
import org.cyclonedx.model.OrganizationalContact
import org.cyclonedx.model.OrganizationalEntity

tasks.cyclonedxDirectBom {
    projectType = Component.Type.APPLICATION
    schemaVersion = Version.VERSION_17
    componentName = "payment-service"
    componentVersion = "2.0.0"

    organizationalEntity = OrganizationalEntity().apply {
        name = "ACME Corporation"
        urls = listOf("https://www.example.com")
        addContact(OrganizationalContact().apply {
            name = "Security Team"
            email = "security@example.com"
        })
    }

    externalReferences = listOf(
        ExternalReference().apply {
            type = ExternalReference.Type.WEBSITE
            url = "https://www.example.com/payment-service"
        }
    )

    licenseChoice = LicenseChoice().apply {
        addLicense(License().apply {
            name = "Apache-2.0"
            url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
        })
    }
}
```

**Groovy DSL:**

```groovy
import org.cyclonedx.Version
import org.cyclonedx.model.Component
import org.cyclonedx.model.ExternalReference
import org.cyclonedx.model.License
import org.cyclonedx.model.LicenseChoice
import org.cyclonedx.model.OrganizationalContact
import org.cyclonedx.model.OrganizationalEntity

def organization = new OrganizationalEntity()
organization.name = 'ACME Corporation'
organization.urls = ['https://www.example.com']

def contact = new OrganizationalContact()
contact.name = 'Security Team'
contact.email = 'security@example.com'
organization.addContact(contact)

def website = new ExternalReference()
website.type = ExternalReference.Type.WEBSITE
website.url = 'https://www.example.com/payment-service'

def license = new License()
license.name = 'Apache-2.0'
license.url = 'https://www.apache.org/licenses/LICENSE-2.0.txt'

def licenses = new LicenseChoice()
licenses.addLicense(license)

tasks.cyclonedxDirectBom {
    projectType = Component.Type.APPLICATION
    schemaVersion = Version.VERSION_17
    componentName = 'payment-service'
    componentVersion = '2.0.0'
    organizationalEntity = organization
    externalReferences = [website]
    licenseChoice = licenses
}
```

An explicit VCS external reference suppresses automatic Git-remote detection. Other explicit reference types are
combined with the automatically detected VCS reference when one is available.

The example configures one Direct SBOM. Configure the same metadata properties on `cyclonedxBom` when they should
describe the Aggregate SBOM's main component or metadata.

### Produce reproducible output

By default every generated SBOM differs from the previous one: `metadata.timestamp` is the time of generation and the
serial number is a random UUID, so an archive or image that embeds the document changes on every build. Set
`timestamp` to make the output reproducible. The same dependencies, configuration, environment-derived metadata, plugin
version, Gradle version, operating system and Java version then produce the same bytes, and the serial number, when
included, is derived from the document's content, so the same document always gets the same serial number and a
different document a different one.

The value is an ISO 8601 date-time with an offset, such as `2026-01-02T03:04:05Z`, or the seconds since the epoch,
which is the form of [`SOURCE_DATE_EPOCH`](https://reproducible-builds.org/docs/source-date-epoch/). The example, in
the root build script, wires that variable into every task of the plugin in every project, and falls back to the time
of the commit being built when it is not set; without a Git checkout and without the variable, the task fails. It also
switches off the build-system reference, which on a CI service names the individual run and would otherwise change the
document on every run. Configure every project: each Direct SBOM needs the timestamp to be reproducible on its own,
and the Aggregate SBOM copies each project's main component, so a build-system reference left on in any project
changes the aggregate as well.

**Kotlin DSL:**

```kotlin
val commitTime = providers.exec {
    commandLine("git", "log", "-1", "--pretty=%ct")
}.standardOutput.asText.map { it.trim() }

allprojects {
    tasks.withType<org.cyclonedx.gradle.BaseCyclonedxTask>().configureEach {
        timestamp = providers.environmentVariable("SOURCE_DATE_EPOCH").orElse(commitTime)
        includeBuildSystem = false
    }
}
```

**Groovy DSL:**

```groovy
def commitTime = providers.exec {
    commandLine 'git', 'log', '-1', '--pretty=%ct'
}.standardOutput.asText.map { it.trim() }

allprojects {
    tasks.withType(org.cyclonedx.gradle.BaseCyclonedxTask).configureEach {
        timestamp = providers.environmentVariable('SOURCE_DATE_EPOCH').orElse(commitTime)
        includeBuildSystem = false
    }
}
```

As in [Configure Direct SBOMs in a multi-project build](#configure-direct-sboms-in-a-multi-project-build), `allprojects`
is a compatibility shortcut; a convention plugin applied to each project avoids the cross-project coupling.

A value in neither form fails the task. The CycloneDX specification prefers a unique serial number for every generated
document, even when its content is unchanged, which is why this stays opt-in. Formatting and ordering may change
between plugin versions, and the document names the Gradle version among its tools, so reproducibility holds for one
plugin version and one Gradle version. The bytes also differ between Windows and other systems, since the line endings
follow the operating system, and between Java 8 and later versions, since Java 8 provides no SHA-3 hashes. `dependsOn`
lists are sorted by ref whether or not a timestamp is set.

Schema 1.0 and 1.1 have no `metadata`, so a document in either carries no timestamp, and the task logs a warning when
one is set.

### Write the BSI TR-03183-2 component fields

[BSI TR-03183-2](https://www.bsi.bund.de/dok/TR-03183-en), the German guideline for SBOMs under the EU Cyber Resilience
Act, requires of every component its file name, whether it is executable, an archive and structured, and its creator.
The plugin derives them from what it already resolves when `includeBsiFields` is `true`; the switch is off by default,
so a document only changes when a build asks for it.

```kotlin
tasks.withType<org.cyclonedx.gradle.BaseCyclonedxTask>().configureEach {
    includeBsiFields = true
}
tasks.cyclonedxBom {
    componentFileName = "payment-service-2.0.0.zip"
}
```

With the switch on, each component with a resolved file carries the properties of the
[BSI property taxonomy](https://github.com/BSI-Bund/tr-03183-cyclonedx-property-taxonomy):

| File | `bsi:component:executable` | `bsi:component:archive` | `bsi:component:structured` |
|------|----------------------------|-------------------------|----------------------------|
| `.jar`, `.war`, `.ear`, `.aar` | `executable` when its own entries hold code, otherwise not written | `archive` | `structured` |
| `.zip`, `.tar`, `.tar.gz`, `.tgz`, `.7z` | `non-executable` | `archive` | `structured` |
| `.so`, `.dll`, `.dylib`, `.jnilib` | `executable` | `no archive` | `unstructured` |
| any other file | only `bsi:component:filename` is written | | |

`bsi:component:filename` is always the name of the resolved file, the one the component's hashes are computed from. A
Java archive contains code when its own entries hold a class file or a shared library. Only its list of entries is read;
the Java archives nested in it are not opened, so an AAR whose only code is its `classes.jar`, an EAR, and a WAR whose
code is only in `WEB-INF/lib` get no `bsi:component:executable`. Finding none does not make it `non-executable`, since
code also comes as scripts and other forms the plugin does not look for, so an archive of resources or metadata gets no
`bsi:component:executable`. A flag is written only when it can be established; a format outside the table gets no flag
rather than a guess. A BOM import has no file, and neither has a project of the build inside another project's Direct
SBOM, since its archive is not resolved there. The main component is described from `componentFileName`, which defaults
to the `jar` task's archive file name on `cyclonedxDirectBom` when that task is enabled; a build that ships another
archive, such as a Spring Boot `bootJar` or a shadow jar, and the Aggregate SBOM, set it themselves. The task does not
read that file, so a Java archive named there gets no `bsi:component:executable`.

Each component's creator is written as `manufacturer`, a field of CycloneDX 1.6 or later; with an older schema the task
logs a warning and writes the properties alone. A resolved module gets the URL of the `<organization>` its own POM
declares, or of the `<scm>` it declares when there is no organization URL, together with the organization's name it
declares. What a module inherits from its parent is left out, since the parent can belong to someone else, although its
`website` and `vcs` references keep it. The main component gets `organizationalEntity`, which then appears both as
`metadata.manufacturer` and as `metadata.component.manufacturer`, the latter without bom-refs, since a bom-ref must be
unique in the document. A module whose own POM declares neither URL gets no creator, and neither does a project of the
build inside another project's Direct SBOM, so that the entity never names the creator of code from an included build;
in the Aggregate SBOM, each project whose Direct SBOM is aggregated carries the entity its own task configures.

Set the switch on every task: the Aggregate SBOM copies components from the Direct SBOMs, so a subproject's components
carry the fields only when its own `cyclonedxDirectBom` wrote them. The decisions behind the mapping are recorded in
[ADR 0014](docs/adr/0014-write-the-bsi-tr-03183-2-component-fields.md).

### Apply the plugin from an initialization script

An initialization script can generate an SBOM without changing a build's files. This is useful in CI or for a build
you do not own.

**Kotlin DSL (`init.gradle.kts`):**

```kotlin
import org.cyclonedx.gradle.CyclonedxPlugin

initscript {
    repositories {
        gradlePluginPortal()
    }
    dependencies {
        classpath("org.cyclonedx.bom:org.cyclonedx.bom.gradle.plugin:3.6.1")
    }
}

rootProject {
    apply<CyclonedxPlugin>()
}
```

Run:

```shell
./gradlew cyclonedxBom --init-script init.gradle.kts
```

**Groovy DSL (`init.gradle`):**

```groovy
import org.cyclonedx.gradle.CyclonedxPlugin

initscript {
    repositories {
        gradlePluginPortal()
    }
    dependencies {
        classpath 'org.cyclonedx.bom:org.cyclonedx.bom.gradle.plugin:3.6.1'
    }
}

rootProject {
    apply plugin: CyclonedxPlugin
}
```

Run:

```shell
./gradlew cyclonedxBom --init-script init.gradle
```

## Using SBOMs with SLSA provenance

SLSA Build levels apply to an artifact's build provenance and build platform, not to its SBOM. This plugin generates
the CycloneDX SBOM; a hosted build platform can separately generate signed SLSA provenance and bind that same artifact
to the SBOM in an SBOM attestation. Applying this plugin alone does not establish a SLSA Build level, and there is no
such thing as a “SLSA-compliant SBOM.”

An artifact must be paired with an SBOM whose boundary describes it. A JAR from one Gradle project normally uses that
project's `cyclonedxDirectBom`. Use `cyclonedxBom` only when the attested distribution represents the same set of
Contributing Projects as the Aggregate SBOM.

### Publishing the Direct SBOM

A Direct SBOM can be published with the artifact it describes. For a normal Maven repository, the `cyclonedx`
classifier follows the convention used by other CycloneDX JVM tooling:

```kotlin
import org.cyclonedx.gradle.CyclonedxDirectTask
import org.gradle.api.publish.maven.MavenPublication

plugins {
    id("org.cyclonedx.bom") version "3.6.1"
    id("maven-publish")
    id("java")
}

val cyclonedxDirectBom = tasks.named<CyclonedxDirectTask>("cyclonedxDirectBom") {
    xmlOutput.unsetConvention()
    includeConfigs = listOf("compileClasspath", "runtimeClasspath")
    jsonOutput.set(
        layout.buildDirectory.file("reports/cyclonedx-direct/${project.name}-${project.version}-cyclonedx.json")
    )
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
            artifact(cyclonedxDirectBom.flatMap { it.jsonOutput }) {
                classifier = "cyclonedx"
                extension = "json"
                builtBy(cyclonedxDirectBom)
            }
        }
    }
}
```

This produces `<artifact>-<version>-cyclonedx.json`. Publication makes the SBOM available to consumers; it does not
sign the document or create SLSA provenance. The Gradle Plugin Portal accepts JAR artifacts but not JSON classifiers,
so projects that publish only there can distribute the same versioned file as a GitHub Release asset instead. This
project uses that release-asset approach for its own SBOM.

### GitHub Actions example

The following release workflow builds one JAR, creates SLSA Build provenance and a CycloneDX SBOM attestation for that
exact artifact, and publishes the versioned SBOM as a GitHub Release asset. Replace the example paths with the single
release artifact described by your Direct SBOM.

```yaml
name: Build and attest

on:
  release:
    types: [published]

permissions:
  contents: write
  id-token: write
  attestations: write

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7

      - uses: actions/setup-java@v5
        with:
          distribution: temurin
          java-version: 21

      - uses: gradle/actions/setup-gradle@v6

      - name: Build artifact and Direct SBOM
        run: ./gradlew jar cyclonedxDirectBom

      - name: Attest SLSA Build provenance
        uses: actions/attest@v4
        with:
          subject-path: build/libs/my-app-1.0.0.jar

      - name: Attest CycloneDX SBOM
        uses: actions/attest@v4
        with:
          subject-path: build/libs/my-app-1.0.0.jar
          sbom-path: build/reports/cyclonedx-direct/my-app-1.0.0-cyclonedx.json

      - name: Publish SBOM with the release
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          gh release upload "${{ github.event.release.tag_name }}" \
            build/reports/cyclonedx-direct/my-app-1.0.0-cyclonedx.json \
            --clobber
```

GitHub documents its artifact provenance attestations as providing SLSA v1 Build Level 2 for supported workflows.
Other hosted build platforms can implement the same two-attestation pattern. Choose action version pinning and release
asset retry behavior that match your project's security policy. This project's own pinned, self-verifying
implementation is in [the release workflow](.github/workflows/ci-publish.yaml).

### Verifying the attestations

Consumers can verify both claims against a downloaded artifact. Provenance is the default predicate; CycloneDX uses
the `https://cyclonedx.org/bom` predicate:

```bash
gh attestation verify my-app-1.0.0.jar --repo owner/repository
gh attestation verify my-app-1.0.0.jar \
  --repo owner/repository \
  --predicate-type https://cyclonedx.org/bom
```

See GitHub's documentation for [artifact attestations](https://docs.github.com/actions/concepts/security/artifact-attestations)
and [`gh attestation verify`](https://cli.github.com/manual/gh_attestation_verify).

## Compatibility history

### Gradle support

| Plugin version | Gradle version |
|----------------|----------------|
| 3.x | 8.4 or newer |
| 2.x | 8.0 or newer |
| 1.x | Earlier than 8.0 |

### CycloneDX schema support

The table records the newest schema supported by each plugin line. Use the newest plugin version compatible with the
Gradle version and downstream CycloneDX consumer in your environment.

| Plugin version | Newest CycloneDX schema | Formats |
|----------------|---------------------------|---------|
| 3.x | 1.7 opt-in; 1.6 default | XML and JSON |
| 2.x | 1.6 | XML and JSON |
| 1.10.x | 1.6 | XML and JSON |
| 1.9.x | 1.6 | XML and JSON |
| 1.8.x | 1.5 | XML and JSON |
| 1.7.x | 1.4 | XML and JSON |
| 1.6.x | 1.4 | XML and JSON |
| 1.5.x | 1.3 | XML and JSON |
| 1.4.x | 1.3 | XML and JSON |
| 1.2.x | 1.2 | XML and JSON |
| 1.1.x | 1.1 | XML |
| 1.0.x | 1.0 | XML |

## Community and contributing

- Read the [CycloneDX specification](https://cyclonedx.org/docs/).
- Ask questions in the [CycloneDX discussion group](https://groups.io/g/CycloneDX) or
  [Slack](https://cyclonedx.org/slack/invite).
- Report bugs and request features in [GitHub Issues](https://github.com/CycloneDX/cyclonedx-gradle-plugin/issues).
- See [CONTRIBUTING.md](CONTRIBUTING.md) before submitting a change.

## License

Copyright (c) OWASP Foundation. All Rights Reserved.

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE).

# CycloneDX SBOM Generation

This context names the documents and boundaries specific to generating CycloneDX SBOMs from Gradle projects.

## Language

**Direct SBOM**:
An SBOM whose boundary is one Gradle project and the resolved dependency evidence selected for that project.
_Avoid_: Per-module BOM, project BOM

**Aggregate SBOM**:
An SBOM that combines the **Direct SBOMs** of its **Contributing Projects** under one main component.
_Avoid_: Fat BOM, merged report

**Contributing Project**:
A Gradle project whose **Direct SBOM** belongs to a particular **Aggregate SBOM**.
_Avoid_: Every subproject, discovered project

**Build Environment Dependency**:
A dependency of the build logic rather than of the software being described. It is excluded from a **Direct SBOM**
unless that boundary is expanded deliberately.
_Avoid_: Project dependency, application dependency

**Metadata Enrichment**:
Additional descriptive evidence, such as licenses and organizational details, attached to a component beyond its
resolved identity and dependency relationships. It is read from the POM the component's artifact embeds, where it
embeds one, and from the component's **Effective POM**, which supplies whatever the embedded POM leaves unsaid.
_Avoid_: Dependency resolution

**Effective POM**:
A component's POM with everything it inherits from its parents and imports resolved, as Maven computes it for a
dependency. Through it a value a component inherits counts as its own for **Metadata Enrichment**, except a
description, which is only ever the component's own because a parent's description describes the parent.
_Avoid_: Parent metadata, effective model

**Unresolved Metadata**:
A component whose **Metadata Enrichment** could not be performed, because the repositories returned no usable POM, the
POM could not be read, or the **Effective POM** could not be completed. Distinct from a component that resolves and
declares nothing, which the document would otherwise present identically, and from an **Unresolved Dependency**.
Recorded on the component, which still reports whatever its own POM declared, since Maven replaces the inherited values
instead of merging into them; which input broke the **Effective POM** is not reported by Maven, so the parent is named
only where the reported failure identifies it, and every other failure is recorded as an incomplete model.
_Avoid_: Missing licenses

**Unresolved Dependency**:
A dependency in a scanned configuration whose module or artifact Gradle could not resolve, so the **Direct SBOM**
either omits the component or lists it without its artifact. Distinct from **Unresolved Metadata**, where the module
and artifact resolved and only the enrichment failed.
_Avoid_: Resolution failure, missing dependency, incomplete SBOM

**Resolved Dependency Graph**:
The component identities, selected versions and dependency relationships that Gradle resolved for the configurations
selected for a **Direct SBOM**, together with the configurations that contributed each component. It is the authority
for which components the document lists and how they relate, per
[ADR 0001](docs/adr/0001-use-resolved-dependency-graphs-as-sbom-evidence.md).
_Avoid_: Dependency tree, declared dependencies, SBOM Evidence

**SBOM Evidence**:
The files read while producing a **Direct SBOM**: the artifacts of the external modules in the **Resolved Dependency
Graph** and every POM read for **Metadata Enrichment**. Distinct from the **Resolved Dependency Graph** itself; the
files are where artifact hashes and enrichment come from, and a change to any of them can change the document.
_Avoid_: Task inputs, resolved dependencies (unqualified), cache key

**SBOM Output Contract**:
The public compatibility surface of produced **Direct SBOMs**, **Aggregate SBOMs**, and their default delivery. It is
versioned with the plugin according to [ADR 0004](docs/adr/0004-version-the-sbom-output-contract-with-the-plugin.md).
_Avoid_: Internal output, report format

**Reproducible SBOM**:
A **Direct SBOM** or **Aggregate SBOM** produced with a supplied timestamp, so that the same **SBOM Evidence**,
**Resolved Dependency Graph**, task configuration, environment-derived metadata, plugin version, Gradle version,
operating system and Java version yield the same bytes. Its serial number names its content rather than the act of
generating it.
_Avoid_: Deterministic BOM, normalized SBOM, fixed-timestamp BOM

**SBOM Attestation**:
A signed statement that binds an artifact, identified by a cryptographic digest, to the **Direct SBOM** or **Aggregate
SBOM** that describes it. The plugin produces the SBOM; a build platform or attestation service binds and signs it.
_Avoid_: SLSA SBOM, signed SBOM file

**Published SBOM**:
A **Direct SBOM** or **Aggregate SBOM** distributed as a versioned release artifact for the component or distribution
whose boundary it describes. Publication makes the document available to consumers but does not itself attest or sign
it; the SBOM and component repositories may differ when their identities and version relationship remain unambiguous.
_Avoid_: SBOM Attestation, embedded SBOM

**Release-SBOM Generator**:
A previously released version of this plugin applied to the release build to produce its **Published SBOM**, rather than
the unreleased candidate implementation. Its configured version identifies the generated SBOM's tool metadata.
_Avoid_: Candidate plugin, bootstrap plugin

**Test Configuration**:
A Gradle configuration treated as test evidence when labeling a component in a **Direct SBOM**. A component is marked
test only when every configuration that contributed it is a **Test Configuration**. Classification is by configurable
name pattern per [ADR 0005](docs/adr/0005-classify-test-configurations-by-name-pattern.md).
_Avoid_: Test dependency, test scope (unqualified), test source set

**Component File**:
The file a component is delivered as: the resolved artifact a **Direct SBOM** hashes, or the archive the build names for
the document's main component. Described by its file name and, where they can be established, by whether it is
executable, an archive and structured, in the terms of BSI TR-03183-2. A BOM import or a project of the build has none.
_Avoid_: artifact (unqualified), deployable, binary

**Component Creator**:
The organization that created and maintains a component, identified by a URL or an email address as BSI TR-03183-2
asks. For a resolved module it is read from what its own POM declares, not what it inherits, the organization first
and the source repository as fallback; the main component has the organizational entity its task configures. A project
has none in another project's **Direct SBOM**.
_Avoid_: publisher, supplier, author, vendor

## Flagged ambiguities

- Prefer **SBOM** in explanatory prose. **BOM** remains correct when referring to CycloneDX specification concepts or
  public API names such as `cyclonedxBom`.
- Unqualified **dependency** can mean a declaration, a resolved component, or a relationship between components.
  Qualify the term when the distinction matters.
- The **SBOM Output Contract** covers parsed CycloneDX meaning, not byte-for-byte serialization. Formatting and ordering
  are not part of the compatibility guarantee when the SBOM remains semantically equivalent.
- The **SBOM Output Contract** is conditioned on the JVM executing the build. Evidence that JVM cannot produce, such as
  an artifact hash whose algorithm no installed security provider offers, is absent rather than fabricated or fatal. Two
  SBOMs generated from identical inputs on different JVMs may therefore differ, and that difference is not a contract
  violation.
- Unqualified **Java 8** can mean the bytecode target of `src/main`, a cell of the test matrix, or the JVM a consumer's
  Gradle build runs on. Say **build JVM** for the last of these; it is the one the **SBOM Output Contract** depends on.
- **Test Configuration** is a labeling concern for components already in a **Direct SBOM**. It is distinct from
  `includeConfigs` / `skipConfigs`, which decide which configurations are scanned into that document.
- An **SBOM Attestation** must preserve the boundary of the SBOM it binds. A per-project artifact normally uses that
  project's **Direct SBOM**; an **Aggregate SBOM** is appropriate only when the attested artifact represents the same
  set of **Contributing Projects**.
- A **Reproducible SBOM** keeps its supplied timestamp and a content-derived serial number, in the schema versions
  that have them: 1.0 has neither, 1.1 has no timestamp. The CycloneDX property taxonomy's `cdx:reproducible` demands
  that time-based and random values be omitted, so the plugin does not write that property; "reproducible" in this
  context means same inputs, same bytes, not that marker.
- Unqualified **artifact** means a module artifact Gradle resolved. The main component's **Component File** is not
  resolved, it is named by the build.
- **manufacturer** is the CycloneDX field a **Component Creator** is written to, as **publisher** is the field that
  carries only the organization's name. Neither names the concept.
- A SLSA Build level applies to an artifact's build provenance and build platform, not to its SBOM. Say “an artifact
  with SLSA Build provenance and an attested CycloneDX SBOM”; avoid “SLSA-compliant SBOM.”

## Example dialogue

> **Developer:** Does every project in the build belong to the Aggregate SBOM?
>
> **Domain expert:** Only a Contributing Project does. Its Direct SBOM is the document consumed during aggregation.
>
> **Developer:** Are build-script libraries included in that Direct SBOM by default?
>
> **Domain expert:** No. They are Build Environment Dependencies and are included only when that boundary is expanded
> deliberately.
>
> **Developer:** Can a minor plugin release make an incompatible change to the generated component identities?
>
> **Domain expert:** No. Component identity is part of the SBOM Output Contract, so that change requires a new major
> plugin version.

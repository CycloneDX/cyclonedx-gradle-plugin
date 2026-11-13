---
status: accepted
---

# Write the component fields of BSI TR-03183-2 on request

BSI TR-03183-2, the German guideline for SBOMs under the EU Cyber Resilience Act, requires of every component its file
name, whether it is executable, an archive and structured, and its creator (section 5.2.2). The plugin resolves the
file and reads the POM of every module, but wrote none of these, so builds that needed them post-processed the document
([issue #865](https://github.com/CycloneDX/cyclonedx-gradle-plugin/issues/865)). With `includeBsiFields` set, a
**Direct SBOM** now writes what the plugin can establish, and leaves out what it cannot (section 3.2.1):

| Field | Written as | Value |
|---|---|---|
| file name | `bsi:component:filename` | the resolved file's name; for the main component, `componentFileName` |
| executable, archive, structured | `bsi:component:executable`, `bsi:component:archive`, `bsi:component:structured`, values from the BSI property taxonomy | by format: a Java archive (`.jar`, `.war`, `.ear`, `.aar`) is a structured archive, and executable when it contains code; a general archive (`.zip`, `.tar`, `.tar.gz`, `.tgz`, `.7z`) is a non-executable structured archive; a shared library (`.so`, `.dll`, `.dylib`, `.jnilib`) is executable, no archive and unstructured; any other file gets no flags |
| creator | `manufacturer`, CycloneDX 1.6 or later | for a resolved module, the organization URL its POM declares or inherits, else its scm URL, with the organization's name; for the main component, `organizationalEntity`, without the bom-refs that `metadata.manufacturer` keeps |

Whether a Java archive contains code is read from its list of entries: a class file other than `module-info.class` or
`package-info.class`, a nested Java archive, or a shared library makes it executable, since section 3.2.6 counts any
file whose code a runtime system executes. Finding none leaves the flag out, because code also comes as scripts and
other forms the plugin does not look for. The main component's archive is known by name only, so it gets no executable
flag. A project of the build gets no creator in another project's **Direct SBOM**; for a **Contributing Project**, the
**Aggregate SBOM** replaces that entry with the project's own main component, which carries the entity its own task
configures.

## Considered options

- **Executable by file name alone.** A jar of resources or metadata only contains no code, so the name would be wrong
  for it.
- **`non-executable` when no code is found.** Wrong for a webjar of scripts or a WAR of JSPs, unless the plugin knew
  every form code takes.
- **The organizational entity for every project of the build.** An included build is a project too, so the entity
  would name the creator of third-party code built from source, and a sibling project of another organization.
- **Defaults for a flag that cannot be established.** The taxonomy wants each flag once per component, which a default
  would satisfy, but a wrong flag is worse than a missing one.
- **`supplier` instead of `manufacturer`.** It reaches schemas before 1.6, but it names who distributes a component, not
  who created it, and the guideline's own mapping names `manufacturer`.
- **The email addresses of a POM's developers.** The guideline prefers an address, but a developer's is a person's, not
  the organization's, and shipping it is a privacy decision the plugin should not take.
- **Read a project's archive to describe it in another project's document.** That task would consume another project's
  `jar` output without depending on it, which
  [issue #776](https://github.com/CycloneDX/cyclonedx-gradle-plugin/issues/776) rejected.

## Consequences

- Off by default, so the **SBOM Output Contract** is unchanged for every existing build and this ships in a minor
  version ([ADR 0004](0004-version-the-sbom-output-contract-with-the-plugin.md)). With the switch on, the property
  names, their values, the format table and the sources of the creator are part of the contract: adding a format, a
  form of code or a fallback is additive, changing what an existing one produces is a major.
- No new file input: the resolved files are already inputs, contents included.
- A nested Java archive counts as code without being opened, so a WAR bundling only resource jars is called executable.
- A consumer checking the taxonomy's cardinality sees a flag missing where it was not established, and a creator missing
  where the POM names neither an organization URL nor an scm URL, or for a project outside the aggregated ones.

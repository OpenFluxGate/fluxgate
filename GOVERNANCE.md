# FluxGate Governance

## Overview

FluxGate is an open-source project hosted under the
[OpenFluxGate](https://github.com/OpenFluxGate) GitHub organisation. This
document describes how decisions are made, how to contribute, the release
cadence, and how users can rely on the project over time.

---

## Current Status: Single-Maintainer Project

FluxGate is currently maintained by one person ([@rojae](https://github.com/rojae)).
Users should be aware of what this means in practice:

* There is no committee. Architectural decisions and releases are made by the
  lead maintainer.
* Pull request reviews are best-effort (typically one to two weeks).
* The project follows [semantic versioning](https://semver.org/), so breaking
  changes are always in major version bumps. The 0.x series is pre-1.0; minor
  bumps in 0.x may include breaking API changes, which are documented in
  [CHANGELOG.md](CHANGELOG.md).
* If you need guaranteed response times or commercial support, FluxGate is
  not the right choice.

---

## Decision Process

| Type | Process |
|---|---|
| Bug fixes and minor improvements | Pull request; maintainer approval required |
| New features | Issue discussion first (feature request template), then PR |
| Breaking API changes | Issue discussion, 30-day comment period, documented in CHANGELOG |
| Security fixes | Private disclosure → patch → coordinated release (see [SECURITY.md](SECURITY.md)) |
| Governance changes | PR to this file; 14-day comment period |

---

## Path to Maintainership

The project welcomes additional maintainers. To be considered:

1. Contribute at least three non-trivial merged pull requests.
2. Demonstrate familiarity with the codebase and coding standards.
3. Engage constructively in issue discussions over at least 60 days.
4. Be nominated (by yourself or an existing maintainer) via a GitHub Discussion.

The lead maintainer makes the final decision. Maintainer status can be
revoked if a maintainer is inactive for 12 months without notice, or for
violation of the [Code of Conduct](CODE_OF_CONDUCT.md).

---

## Release Cadence

* **Patch releases** (0.x.y → 0.x.y+1): as needed for bug and security fixes,
  typically within two weeks of a confirmed issue.
* **Minor releases** (0.x → 0.x+1): roughly every two to three months, when a
  meaningful set of features or improvements is ready. No fixed schedule.
* **Major releases**: no firm timeline. 1.0 is planned when the API is stable
  enough to commit to long-term compatibility.

Release notes are in [CHANGELOG.md](CHANGELOG.md). Each release tag is signed
with a GPG key and published to Maven Central.

---

## Deprecation and Support Policy

### Semantic Versioning Promise

FluxGate uses [Semantic Versioning 2.0.0](https://semver.org/).

* **Patch** (Z): backwards-compatible bug fixes only.
* **Minor** (Y, in 1.x+): backwards-compatible new functionality. In 0.x, a
  minor bump may include small breaking API changes; these are always documented
  under `### Breaking Changes` in CHANGELOG.md.
* **Major** (X): breaking changes.

### Deprecation Lifecycle

1. An API element is annotated `@Deprecated` with a Javadoc `@deprecated` note
   explaining the replacement.
2. The deprecation is mentioned under `### Deprecated` in the CHANGELOG entry
   for the release where it appears.
3. The deprecated element is **not removed earlier than the next minor release
   after the release that documented the deprecation**. In concrete terms: if
   an element is deprecated in 0.5.0, it will not be removed before 0.6.0, and
   the removal will itself be a CHANGELOG entry under `### Removed`.
4. In the pre-1.0 (0.x) series, this gives at least one minor-release cycle of
   warning. After 1.0, deprecated public APIs remain available for the rest of
   the same major line; removal requires the next major release.

### Spring Boot 2.7 Starter: Deprecated in 0.6.0, Removed in 0.7.0

**`fluxgate-spring-boot2-starter` is deprecated in 0.6.0 and removed in 0.7.0.**

Spring Boot 2.7 reached OSS end-of-life in November 2023. Following the
[deprecation lifecycle](#deprecation-lifecycle), 0.6.0 marks the starter's public annotations
`@Deprecated(forRemoval = true)`, logs one startup warning, and records the deprecation in the
CHANGELOG. This notice, the CHANGELOG entry and a pinned GitHub Discussion are the
[end-of-life](#end-of-life) announcement for the starter.

Until it is removed, the starter receives:

* Security fixes for issues in FluxGate's own code.
* Bug fixes where the fix requires no new Spring or Jakarta API.

It does **not** receive new features, updates for new Spring Boot 2.x releases (there will be
none), or dependency upgrades beyond security patches.

The last 0.6.x patch that contains the starter is released no earlier than 90 days after 0.6.0,
even if 0.7.0 ships first. 0.7.0 then removes the starter and the Java 11 sample. Teams should
move to `fluxgate-spring-boot4-starter` on Spring Boot 4; Boot 3.5 also reached OSS end-of-life,
so moving to the Boot 3 starter alone does not restore upstream OSS security maintenance.
[Migration steps](fluxgate-spring-boot2-starter/README.md#deprecated-in-060)

### Java 17 Baseline from 0.7.0

0.6.0 still compiles the core, MongoDB and Redis SDKs, Spring-free Control Support and the
testkit for Java 11. From 0.7.0 every FluxGate module requires Java 17, together with the removal
of the Boot 2 starter. Applications on Java 11 stay on 0.6.x until they upgrade the JVM.

<a id="supported-spring-boot-and-java-matrix"></a>

### 0.6.0 Spring Boot and Java matrix

| FluxGate scope | Spring Boot tested | Java class target | Consumer JVMs in CI | Upstream Spring Boot OSS support |
|---|---|---|---|---|
| Core, Mongo and Redis SDKs, Spring-free Control Support, testkit | Not required | 11 (17 from 0.7.0) | 11, 17, 21 | Not applicable |
| Boot 2 starter, deprecated and removed in 0.7.0 | 2.7.18 / Spring 5.3 | 11 | 11, 17, 21 | Ended |
| Boot 3 starter | 3.5.16 / Spring 6.2 | 17 | 17, 21, 25 | Ended 2026-06-30 |
| Boot 4 starter | 4.0.10, 4.1.3 and 4.2.0 / Spring 7.0 and 7.1 | 17 | 17, 21, 25 | 4.0 until 2026-12-31, 4.1 until 2027-07-31, 4.2 until 2027-12-31 |
| Envoy authorization server, optional Spring integration in Control Support | 3.5.16 | 17 | 21 | Ended 2026-06-30 |

The publishing build uses JDK 21. JDK 25 also runs a class-target and configuration-metadata
packaging check. Support is stated for the exact Boot patches and JVMs above. Other Boot 4
patches are expected to work but are not tested. The upstream support dates come from the
[Spring Boot support policy](https://spring.io/projects/spring-boot#support); the Boot 4 starter
is the only FluxGate Spring integration on a line that Spring still maintains as open source.
[Boot 4 application guide](fluxgate-spring-boot4-starter/README.md)

### 0.5.0 Spring Boot and Java matrix

This table describes the published **0.5.0** release, which is not an LTS line.
Compatibility and upstream security maintenance are separate. Server support scope remains
pending; the [security policy](SECURITY.md#050-source-preparation) records the remaining boundary.

| FluxGate scope | Spring Boot | Java minimum | Status |
|---|---|---|---|
| Core, Mongo and Redis SDK | Not required | 11 | Java 11-compatible library line; the full build uses Java 21 |
| Boot 2 starter | 2.7.18 / Spring 5.3.39 | 11 | Legacy compatibility; upstream OSS EOL, conditional advisories remain |
| Boot 3 starter and Spring control integration | 3.5.16 / Spring 6.2.19 | 17 | Legacy compatibility; upstream OSS EOL |
| Current Envoy authorization server | 3.5.16 / Spring 6.2.19 | 17 | Published in 0.5.0; maintained server baseline and residual advisories unresolved |

Java 11 is required to compile the core library and the boot2 starter. Java 17
is required to run the boot3 starter. Java 21 is required for the sample
standalone-java21 module.

### End-of-Life

A release line reaches end-of-life when the corresponding Spring Boot line does
(see the [Spring Boot support policy](https://spring.io/projects/spring-boot#support)).
This bounds the supported Spring integration, not the Java-only engine. Keeping a legacy
compatibility artifact does not extend upstream OSS maintenance. No FluxGate line is LTS yet: 0.5.x
receives security fixes until 0.6.0 is published ([SECURITY.md](SECURITY.md#supported-versions)), and
an LTS maintenance period, backport scope and EOL date will be recorded here before any line is
called LTS.
EOL will be announced **at least 90 days before the final patch release**,
giving teams time to plan their migration. The announcement is made in a
CHANGELOG entry, an update to this table, and a pinned GitHub Discussion post.

---

## Code of Conduct

All participants are expected to follow the
[Contributor Covenant Code of Conduct](CODE_OF_CONDUCT.md).

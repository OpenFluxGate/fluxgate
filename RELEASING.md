# FluxGate Release Checklist

For the 0.7.0 line the JDK 21 publishing build covers ten Maven POMs and nine binary JARs (the testkit is published for the first time), together with sources, Javadoc and the aggregate SBOM. Run the independent applications from a clean local Maven installation before promotion. The Boot 4 advisory check resolves its own runtime tree and queries reviewed high/critical advisories. The existing scoped exceptions apply to the legacy starters. [Boot 4 consumer contract](fluxgate-spring-boot4-starter/README.md)

> Verify both Boot 2 and Boot 3 on the release candidate. Dependency Review blocks every high or critical advisory except the Boot 2 HTTP Invoker record, and the release workflow checks that neither legacy starter declares Spring MVC before signing and uploading. The seven MVC test records accepted for 0.5.0 are closed. [Spring dependency notice](docs/release-0.5.0-readiness.md#closed-in-051)


This document is for maintainers who are cutting a release.

## Prerequisites

* Signing key configured: `~/.gnupg` with the key registered in Maven Central.
* `MAVEN_CENTRAL_USERNAME` and `MAVEN_CENTRAL_PASSWORD` available (or stored in
  the GitHub Actions environment named `release`).
* You are on a dedicated `release/x.y.z` branch (created from `main`, or from
  `maintenance/X.Y.x` for a patch) with a
  clean working tree. The release workflow triggers only on pushes to
  version-shaped branches (`release/X.Y.Z` or `release/X.Y.Z-qualifier`), so a
  release branch is required, and a branch such as `release/0.4-hardening`
  never triggers it.

---

## Release Steps

### 1. Decide the Version

Follow [Semantic Versioning 2.0.0](https://semver.org/).

```
0.X.Y  →  patch    bug fixes only
0.X+1  →  minor    new features; may include small breaking changes (0.x series)
1.0.0  →  major    full stability guarantee begins
```

From 0.7.0 on, FluxGate and [FluxGate Studio](https://github.com/OpenFluxGate/fluxgate-studio)
share the first two numbers: Studio 0.7.x is built on and tested with FluxGate 0.7.x. Take the next
minor number for both projects together. The patch number may differ, because a fix in one project
does not need a release of the other. FluxGate has no 0.6.0, because Studio had already used 0.6.0
and 0.6.1 when the numbers were brought together.

### 2. Update CHANGELOG.md

Move the changes belonging to the release into its dated CHANGELOG section. Preserve earlier version records.
Write the release notes, and bring `README.md`, `SECURITY.md`, `GOVERNANCE.md` and `ROADMAP.md` to the released line in the same commit.

```markdown
## [0.7.0] – YYYY-MM-DD
### Added
...
### Changed
...
### Fixed
...
### Deprecated
...
### Removed
...
### Security
...
```

Remove empty sections. At the bottom, point the `[Unreleased]` link at `v0.7.0...HEAD` and add
`[0.7.0]: https://github.com/OpenFluxGate/fluxgate/compare/v0.5.1...v0.7.0`.
Commit the CHANGELOG update to the release branch:

```bash
git commit -am "chore: release 0.7.0 – update CHANGELOG"
```

### 3. Bump the Version

Use Maven Versions plugin — do **not** edit pom files manually:

```bash
./mvnw versions:set -DnewVersion=0.7.0 -DgenerateBackupPoms=false
git commit -am "chore(release): bump version to 0.7.0"
```

Documents, issue templates, the `Dockerfile` of the Envoy service and the scripts under `deploy/`
name the version too. List them with the number and the line of the previous release and the SNAPSHOT
number, and change every line that means the current release in the same commit:

```bash
git grep -nE "0\.5\.(1|x)|0\.7\.0-SNAPSHOT" -- ':!CHANGELOG.md' ':!docs/release-*' ':!*pom.xml'
```

Verify the parent and all child modules show the new version:

```bash
./mvnw help:evaluate -Dexpression=project.version -q -DforceStdout
```

### 4. Run the Full Test Suite Locally

```bash
./mvnw -B verify -Predis-cluster-it -Dfluxgate.redis.cluster.require=true -Dfluxgate.it.require=true
```

`-Dfluxgate.redis.cluster.require=true` turns the cluster ITs from "skip when unreachable" into
failures; the release workflow passes it, so a release cannot go out with the cluster tests skipped.
`-Dfluxgate.it.require=true` does the same for the MongoDB and Redis end-to-end tests in the
unpublished `fluxgate-integration-tests` module.
(The workflow also pins `maven-wrapper.jar` by SHA-256 before running `mvnw`; the
`wrapperSha256Sum` property is not used because macOS's BSD `sha256sum` rejects it.)

All tests must pass. Resolve any failures before tagging. The Redis Cluster tests need a cluster on
`localhost:7100-7105` (`docker compose -f docker/infra/redis-cluster.yml up -d`); the release workflow
starts one itself.

For the packaged-consumer check, point `JAVA11_HOME`, `JAVA17_HOME`, `JAVA21_HOME` and `JAVA25_HOME` at the four test JVMs. Set `FLUXGATE_REDIS_URI`, `FLUXGATE_REDIS_CLUSTER_URI` and `FLUXGATE_MONGO_URI` to disposable services. Run from the Core checkout.

```bash
export JAVA_HOME="$JAVA21_HOME"
CANDIDATE_M2=$(mktemp -d)
CONSUMER_OUTPUT=$(mktemp -d)
./mvnw -B -Dmaven.repo.local="$CANDIDATE_M2" clean install -DskipTests
python3 .github/scripts/check-starter-packages.py
bash .github/scripts/check-consumer-matrix.sh "$CANDIDATE_M2" "$CONSUMER_OUTPUT"
python3 .github/scripts/check-packaged-apps.py "$CONSUMER_OUTPUT/samples-envoy" "$CANDIDATE_M2"
```

### 5. Tag and Push the Release Branch

Create a signed tag on the release branch, then push **both the branch and
the tag** to the remote. The release workflow (`.github/workflows/release.yml`)
triggers on pushes to branches matching `release/[0-9]+.[0-9]+.[0-9]+` or
`release/[0-9]+.[0-9]+.[0-9]+-*`; pushing only the tag is not enough to trigger
it.

```bash
git tag -s -u 15B43B5AFC7552E0B1AE9AE5AA145AD232EC597B v0.7.0 -m "Release 0.7.0"
git push origin release/0.7.0 v0.7.0
```

`-u` names the pinned release key. Without it Git looks for a key with your own name and address.

Pushing the branch triggers `.github/workflows/release.yml`, which:

1. Derives the version from the branch name (`release/0.7.0` → `0.7.0`) and refuses anything
   that is not `release/X.Y.Z[-qualifier]` (no `SNAPSHOT`).
2. Verifies that the tag `v<version>` exists and points at the branch HEAD. If the tag is missing
   or points elsewhere, the job fails before anything is built or deployed. This is why the branch
   and the tag are pushed together.
3. Sets the version from the branch name with `versions:set` (a no-op when [§3 Bump the Version](#3-bump-the-version) already bumped
   the poms to the same version) and runs `./mvnw -B verify
   -Predis-cluster-it -Dfluxgate.redis.cluster.require=true -Dfluxgate.it.require=true` against MongoDB, Redis and a Redis
   Cluster service container: unit tier, integration tier including the Redis Cluster tests (which
   fail rather than skip when the cluster is unreachable), and the coverage gates.
4. Imports the signing key and verifies the tag before anything is published: the tag must be an
   annotated tag with a good signature from the release key pinned as `RELEASE_SIGNING_FINGERPRINT`
   in `release.yml`, and the imported signing key must be that same key. GitHub may still show the
   tag as unverified when the key is not uploaded to the maintainer's GitHub account; the workflow
   check does not depend on that badge.
5. Signs and deploys (`-Prelease`) to Maven Central via the Sonatype Central Publishing Plugin
   exactly these artifacts: the parent POM `fluxgate`, `fluxgate-core`, `fluxgate-redis-ratelimiter`,
   `fluxgate-mongo-adapter`, `fluxgate-spring-boot2-starter`, `fluxgate-spring-boot3-starter`, `fluxgate-spring-boot4-starter` and
   `fluxgate-control-support`, plus `fluxgate-envoy-extauth` and `fluxgate-testkit`. `fluxgate-integration-tests`, `fluxgate-benchmarks`, `fluxgate-samples` and
   every sample module set `maven.deploy.skip` (directly or through `fluxgate-samples`) and are
   listed in the plugin's `excludeArtifacts` in the root `pom.xml`.
6. Attests build provenance for every released JAR (binary, sources, Javadoc) and the SBOM, attests
   the CycloneDX SBOM (`target/bom.json`) for the nine binary JARs, and writes `SHA256SUMS`. The
   attestations are signed through GitHub's Sigstore integration and stored with the repository.
   When one of them fails, the job ends red but still does the rest of this list.
7. Creates a GitHub Release with auto-generated release notes and attaches the module jars
   (core, redis-ratelimiter, mongo-adapter, boot2-starter, boot3-starter, boot4-starter, control-support, envoy-extauth, testkit),
   then attaches `bom.json` and `SHA256SUMS`.

### 6. Verify the GitHub Release

After the workflow succeeds:

* Open the GitHub Release page for `v0.7.0`. Put a link to the release notes on top of the generated
  text: `https://github.com/OpenFluxGate/fluxgate/blob/v0.7.0/docs/release-0.7.0.md`.
* Confirm all JARs (core, redis, mongo, boot2-starter, boot3-starter, boot4-starter, control-support, envoy-extauth, testkit) are listed.
* Confirm `bom.json` and `SHA256SUMS` are attached as release assets.
* Confirm the attestations exist and match what Maven Central serves. Download a JAR from Central
  and check its provenance, SBOM attestation, checksum and signature:

```bash
V=0.7.0
curl -fsSLO "https://repo.maven.apache.org/maven2/io/github/openfluxgate/fluxgate-core/$V/fluxgate-core-$V.jar"
curl -fsSLO "https://repo.maven.apache.org/maven2/io/github/openfluxgate/fluxgate-core/$V/fluxgate-core-$V.jar.asc"
gh attestation verify "fluxgate-core-$V.jar" --repo OpenFluxGate/fluxgate \
  --signer-workflow OpenFluxGate/fluxgate/.github/workflows/release.yml
gh attestation verify "fluxgate-core-$V.jar" --repo OpenFluxGate/fluxgate \
  --predicate-type https://cyclonedx.org/bom
gh release download "v$V" --repo OpenFluxGate/fluxgate --pattern SHA256SUMS
grep " fluxgate-core-$V.jar\$" SHA256SUMS | sha256sum -c -
gpg --verify "fluxgate-core-$V.jar.asc" "fluxgate-core-$V.jar"
```

  `gpg --verify` must report a good signature from the key in `RELEASE_SIGNING_FINGERPRINT`.
* Confirm the Maven Central listing shows the new version (allow up to 30 minutes
  for propagation).

### 7. SBOM Verification

```bash
# Download the attached bom.json from the GitHub Release and validate locally
python3 -c "import json; d=json.load(open('bom.json')); print(d['bomFormat'], d['specVersion'], len(d['components']), 'components')"
# Expected output: CycloneDX 1.5 <N> components
```

### 8. Post-Release

* Merge the release branch back into `main` through a PR (`release/0.7.0` → `main`). Do not
  push to `main` directly.
* Reset the version to the next SNAPSHOT on a branch from the updated `main`, and merge it through
  a PR as well. In the same commit, re-add an empty `## [Unreleased]` heading at the top of
  `CHANGELOG.md` (the compare links were already updated in step 2):

```bash
git checkout main && git pull
git checkout -b chore/0.8.0-snapshot
./mvnw versions:set -DnewVersion=0.8.0-SNAPSHOT -DgenerateBackupPoms=false
# the Envoy image and the local deployments copy the JAR by its full name
git grep -lF 'fluxgate-envoy-extauth-0.7.0.jar' -- fluxgate-envoy-extauth deploy |
  xargs perl -pi -e 's/fluxgate-envoy-extauth-0\.7\.0\.jar/fluxgate-envoy-extauth-0.8.0-SNAPSHOT.jar/'
# edit CHANGELOG.md: add an empty "## [Unreleased]" heading at the top
git commit -am "chore: prepare for next development iteration 0.8.0-SNAPSHOT"
git push origin chore/0.8.0-snapshot
# open a PR from chore/0.8.0-snapshot into main and merge it
```

* Merge the two PRs back-to-back: between them `main` is at the release version, so nothing else
  should land on `main` until the SNAPSHOT PR is in.

* After a minor release, release FluxGate Studio under the same first two numbers, built on the
  version that is now on Maven Central.
* Announce on GitHub Discussions and update the FluxGate Studio README if the
  release includes API changes. For 0.7.0 create and pin the Discussion that announces the end of the
  Boot 2 starter and of Java 11, which [GOVERNANCE.md](GOVERNANCE.md#end-of-life) names.

---

## Approving the Release Environment as the Only Maintainer

The `release` environment requires approval from a reviewer, and prevents self-review, so that
publishing needs two people. FluxGate has one maintainer
([GOVERNANCE.md](GOVERNANCE.md#current-status-single-maintainer-project)), who pushes the release
branch and cannot approve the run they started. Until a second approver exists, the maintainer may
use the administrator bypass on the waiting deployment, under all of these conditions:

1. The release branch was cut from a `main` commit on which every required build passed (Java 11 /
   Boot 2, Java 17 / Boot 3, Java 21 all modules). For a patch release it is a commit of
   `maintenance/X.Y.x` with the same builds passed. Dependency Review runs only on pull requests,
   so it passed on the pull request that brought the commit to that branch. The only commits on top
   are those of steps 2 and 3: the CHANGELOG with the release texts, and the version.
2. The run was started by pushing `release/X.Y.Z` together with the signed tag `vX.Y.Z` on its
   head. The approval comes before the first step, because the workflow is a single job. That job
   then runs the full test suite and publishes only if it passes.
3. Nothing was pushed to the release branch after the tag.
4. The maintainer records the bypass before approving: a comment on the release pull request (or
   the release tracking issue) with the workflow run URL, the commit, the tag and the reason
   "single maintainer bypass". Link the comment from the GitHub Release notes afterwards.

Before approving, look at <https://status.sigstore.dev> and wait while an incident is open. The
attestations need this service, and one that fails cannot be made later.

The bypass replaces the second person, so the workflow carries controls that a reader can check
without trusting the maintainer:

| Control | Where | How to check it |
|---|---|---|
| Signed tag from the pinned release key | `Verify the release tag signature` step | `git verify-tag vX.Y.Z` with the release public key |
| Signed Maven Central artifacts | `maven-gpg-plugin` in the `release` profile | `gpg --verify` on the `.asc` next to each artifact |
| Build provenance attestation | `Attest build provenance` step | `gh attestation verify <jar> --repo OpenFluxGate/fluxgate` |
| SBOM and SBOM attestation | CycloneDX aggregate SBOM, `Attest the SBOM` step | `bom.json` release asset, `gh attestation verify --predicate-type https://cyclonedx.org/bom` |
| Checksums | `SHA256SUMS` release asset | `sha256sum -c` |

After publishing, run the checks in [§6](#6-verify-the-github-release) and add the results to the
bypass record.

### When a second approver joins

1. Add them as a required reviewer of the `release` environment and keep "Prevent self-review" on.
2. Turn off "Allow administrators to bypass configured protection rules" for the environment.
3. Remove this section and the bypass record step from the release checklist in the same pull
   request. Keep the compensating controls: they also protect consumers when two people approve.

### Rotating the release signing key

Change the `GPG_PRIVATE_KEY` and `GPG_PASSPHRASE` secrets and `RELEASE_SIGNING_FINGERPRINT` in
`release.yml` together, publish the new public key to the key server Maven Central reads, and sign
the next tag with the new key. A release with a mismatched key fails before publishing.

## Pinned Release Tooling

Workflow actions are pinned to a commit. The table lists what the release workflow runs; update a
pin only together with its tag comment.

| Tool | Version | Pin |
|---|---|---|
| `actions/checkout` | v4.4.0 | `11d5960a326750d5838078e36cf38b85af677262` |
| `actions/setup-java` | v4.9.1 | `cf277c60eb25467037889841efdb72551f06f6c3` |
| `crazy-max/ghaction-import-gpg` | v6.3.0 | `e89d40939c28e39f97cf32126055eeae86ba74ec` |
| `actions/attest` | v4.2.2 | `1e69f48acb82d1966a394da916b4c1698aa569d6` |
| `softprops/action-gh-release` | v2.6.2 | `3bb12739c298aeb8a4eeaf626c5b8d85266b0e65` |
| Maven wrapper JAR | 3.2.0 | SHA-256 `e63a53cfb9c4d291ebe3c2b0edacb7622bbc480326beaa5a0456e412f52f066a` |
| `maven-gpg-plugin` | 3.2.7 | root `pom.xml` |
| `central-publishing-maven-plugin` | 0.12.0 | root `pom.xml` |
| `cyclonedx-maven-plugin` | 2.9.1 | root `pom.xml` |
| `maven-help-plugin` | 3.6.0 | `release.yml` |
| `versions-maven-plugin` | 2.26.0 | root `pom.xml` |

---

## Emergency Patch Release

If you need to patch a released version while `main` already has unrelated in-progress work:

1. Create `maintenance/X.Y.x` from the release tag, or use the existing one.
2. Bring in the fixes, the changelog and the version (steps 2–4) through PRs against that branch, so CI runs on them.
3. Create `release/X.Y.Z` from it and follow steps 5–7, including the [approval conditions](#approving-the-release-environment-as-the-only-maintainer). Skip step 8: it resets `main` to the next SNAPSHOT,
   which a patch branch must not do.
4. Backport the CHANGELOG entry and fix to `main` via a separate PR.

---

## Rollback

If the workflow fails before "Publish to Maven Central", nothing is published and the job can run
again. If it fails in or after that step, look the version up in the Central portal first. When it
is there, do not run the job again. If the GitHub Release is missing, create it by hand with the
jars that Maven Central serves, `bom.json` and a `SHA256SUMS` file of them. From 0.7.0 on, Maven
Central also has `bom.json`, as `fluxgate-X.Y.Z-cyclonedx.json` next to the parent POM. Provenance
can only be attested by the run that built the files, so say in the release notes which
attestations are missing.

Maven Central deployments cannot be deleted. If a broken release reaches Central:

1. Immediately tag a new patch with the fix (`v0.4.1`).
2. Add a `### Security` or `### Fixed` note at the top of the new release notes
   describing the problem.
3. Open a GitHub Security Advisory if the issue is a security defect.

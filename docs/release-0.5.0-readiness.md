# 0.5.0 release readiness

[한국어](release-0.5.0-readiness.ko.md)

This page records the preparation of 0.5.0, published on 20 November 2026. Its scope includes Spring Boot 2 and 3, replacing Redis
`KEYS` with `SCAN`, and separately released Studio UI fixes. Both starter sources, the
Boot 2 Java 11 sample, reactor entries, and Java 11 / Boot 2 CI were restored from
`2423129`.

## Spring dependency notice

> **Closed in 0.5.1.** Neither starter declares `spring-webmvc` any more, so the seven MVC test
> records below no longer apply to the build. The HTTP Invoker record for Boot 2 stays until the
> Boot 2 starter is removed. See [Closed in 0.5.1](#closed-in-051).

Dependency Review reported seven MVC records across the two starter POMs. Both starters
declare `spring-webmvc` with Maven `test` scope for MockMvc coverage of the rate-limit
exception mapping. Adding either starter alone does not put that MVC dependency on the
application runtime classpath.

| Starter | Test dependency | GitHub advisory | Spring notice |
| --- | --- | --- | --- |
| Boot 2 | `org.springframework:spring-webmvc:5.3.39` | [GHSA-3chg-m5w7-qfv5](https://github.com/advisories/GHSA-3chg-m5w7-qfv5) | [CVE-2026-41845](https://spring.io/security/cve-2026-41845/) |
| Boot 2 | `org.springframework:spring-webmvc:5.3.39` | [GHSA-cx7f-g6mp-7hqm](https://github.com/advisories/GHSA-cx7f-g6mp-7hqm) | [CVE-2024-38816](https://spring.io/security/cve-2024-38816/) |
| Boot 2 | `org.springframework:spring-webmvc:5.3.39` | [GHSA-g5vr-rgqm-vf78](https://github.com/advisories/GHSA-g5vr-rgqm-vf78) | [CVE-2024-38819](https://spring.io/security/cve-2024-38819/) |
| Boot 2 | `org.springframework:spring-webmvc:5.3.39` | [GHSA-pc63-qcmh-9cmg](https://github.com/advisories/GHSA-pc63-qcmh-9cmg) | [CVE-2026-47884](https://spring.io/security/cve-2026-47884/) |
| Boot 2 | `org.springframework:spring-webmvc:5.3.39` | [GHSA-x23c-287f-qqv5](https://github.com/advisories/GHSA-x23c-287f-qqv5) | [CVE-2026-41842](https://spring.io/security/cve-2026-41842/) |
| Boot 3 | `org.springframework:spring-webmvc:6.2.19` | [GHSA-j9f9-w8pj-32f8](https://github.com/advisories/GHSA-j9f9-w8pj-32f8) | [CVE-2026-47890](https://spring.io/security/cve-2026-47890/) |
| Boot 3 | `org.springframework:spring-webmvc:6.2.19` | [GHSA-pc63-qcmh-9cmg](https://github.com/advisories/GHSA-pc63-qcmh-9cmg) | [CVE-2026-47884](https://spring.io/security/cve-2026-47884/) |

GHSA-pc63-qcmh-9cmg appears on both Spring Framework lines, giving seven records for six
distinct advisories. The [release maintainer](../MAINTAINERS.md) owns the temporary
CI exception for these seven test records. It expires at **2027-02-01 00:00 UTC**, after
the [second acceptance](#release-owner-reacceptance-2026-12-10) moved it from
2026-12-19 00:00 UTC.
Each PR run checks the dependency comparison. Before publishing, the release workflow
checks both starters' effective POMs again, even if the PR passed before the deadline.
Reevaluate the exception sooner if dependency versions or scopes, starter use, advisory
applicability, or patch availability change. Consumer applications must assess their own
runtime dependencies.

Boot 2 separately declares optional `org.springframework:spring-web:5.3.39` for servlet
filter integration. This declaration does not transitively install Spring Web in the
consumer application. Dependency Review classifies it as runtime and records
[GHSA-4wrc-f8pq-fpqp (CVE-2016-1000027)](https://github.com/advisories/GHSA-4wrc-f8pq-fpqp).
Its separate exception rests on the starter's use of Spring Web for the filter and its
absence of HTTP Invoker use. Applications that supply Spring Web themselves must assess
their use of HTTP Invoker and Java deserialization independently. Spring Framework 6
removed the affected HTTP Invoker components.

### Release owner acceptance (2026-11-20)

On 2026-11-20 the [release maintainer](../MAINTAINERS.md) accepted the eight records above
as 0.5.0 release conditions.

| Target | Records | Basis | Review by |
| --- | --- | --- | --- |
| Boot 2 test dependency `spring-webmvc:5.3.39` | 5 | MockMvc tests only; not passed on to starter users | 2026-12-19 00:00 UTC (CI exception expiry) |
| Boot 3 test dependency `spring-webmvc:6.2.19` | 2 | MockMvc tests only; not passed on to starter users | 2026-12-19 00:00 UTC (CI exception expiry) |
| Boot 2 optional `spring-web:5.3.39` (GHSA-4wrc-f8pq-fpqp) | 1 | Optional filter dependency; no HTTP Invoker use | 2026-12-19 (no expiry in code) |

### Release owner reacceptance (2026-12-10)

On 2026-12-10 the [release maintainer](../MAINTAINERS.md) reviewed the eight records again
before the first expiry. No public Spring Framework release fixes them on the lines the
starters use. Maven Central's newest public releases are still 5.3.39 and 6.2.19, and the
Spring notices list every same-line MVC fix, up to 5.3.50 and 6.2.20, as enterprise support only.
GHSA-4wrc-f8pq-fpqp still names 6.0.0, where HTTP Invoker was removed, as its first
patched version.

| Target | Records | Decision | Closed by | Review by |
| --- | --- | --- | --- | --- |
| Boot 2 test dependency `spring-webmvc:5.3.39` | 5 | Accepted again | 0.6.0 removes the MockMvc tests and this test dependency | 2027-02-01 00:00 UTC (CI exception expiry) |
| Boot 3 test dependency `spring-webmvc:6.2.19` | 2 | Accepted again | 0.6.0 removes the MockMvc tests and this test dependency | 2027-02-01 00:00 UTC (CI exception expiry) |
| Boot 2 optional `spring-web:5.3.39` (GHSA-4wrc-f8pq-fpqp) | 1 | Kept; no public 5.3.x fix, no HTTP Invoker use | Removal of the Boot 2 starter | 2027-02-01 or the 0.6.0 release, whichever comes first (no expiry in code) |

What this record calls 0.6.0 is released as 0.7.0, the first number that FluxGate and FluxGate
Studio share.

The new expiry covers the 0.6.0 preparation. Removing MockMvc does not depend on the other
0.6.0 changes, so it can reach `main` before that date. Once both starters no longer
declare `spring-webmvc`, the release check passes on any date. If the MockMvc removal has
not reached `main` by the expiry, the release maintainer must review the records again
before any release.

These checks hold the acceptance to that scope:

- The PR check `Enforce scoped advisory policy` fails in any of these cases:
  - The seven exceptions or their expiry in `check_dependency_advisories.py` change.
  - Either starter POM moves `spring-webmvc` out of test scope or to a version other than
    the excepted one.
  - Another published module declares `spring-webmvc`.
- Java 21 CI fails if `spring-webmvc` reaches either starter's runtime dependency tree,
  optional dependencies included, directly or transitively.
- The release workflow rechecks test scope and expiry in the effective POMs just before
  publishing.

<a id="closed-in-051"></a>

### Closed in 0.5.1

The Boot 2 and Boot 3 starters no longer declare `spring-webmvc` in any scope. Their tests of
`RateLimitExceededExceptionHandler` call the handler directly inside a mock servlet request and
select the advice with the Spring Web types that Spring MVC uses for that choice. The Boot 3
filter sample and the Boot 2 Java 11 sample, which ship Spring MVC themselves, run the same
mapping through a real `DispatcherServlet`. This closes the seven test records before their
2027-02-01 00:00 UTC expiry.

| Target | Records | Status | How the build proves it |
| --- | --- | --- | --- |
| Boot 2 test dependency `spring-webmvc:5.3.39` | 5 | Closed | The starter POM has no `spring-webmvc`. A starter test fails if `DispatcherServlet` is on its test classpath |
| Boot 3 test dependency `spring-webmvc:6.2.19` | 2 | Closed | Same as Boot 2 |
| Boot 2 optional `spring-web:5.3.39` (GHSA-4wrc-f8pq-fpqp) | 1 | Kept, no expiry in code | Removed with the Boot 2 starter. Reviewed for the 0.7.0 release on 2026-12-28 and kept, because there is still no public 5.3.x fix. Reviewed again by 2027-02-01 or at the 0.8.0 release, whichever comes first |

The checks now hold this state:

- `Enforce scoped advisory policy` accepts no test-scope exception. Only the Boot 2 HTTP Invoker
  record, matched by its exact runtime identity, is accepted. Adding `spring-webmvc` 5.3.39 or
  6.2.19 to any manifest fails the PR. The policy tests also fail if any published module
  declares `spring-webmvc`.
- Java 21 CI still fails if `spring-webmvc` reaches either starter's runtime dependency tree.
- Before signing and uploading, the release workflow reads both starters' effective POMs and
  fails if either declares `spring-webmvc` in any scope or version.

### Check your application runtime

Run the command for your build from the application module, with the profiles and
dependency settings used to build the deployment.

```bash
./mvnw dependency:tree -Dscope=runtime '-Dincludes=org.springframework:spring-web,org.springframework:spring-webmvc'
```

```bash
./gradlew dependencyInsight --configuration runtimeClasspath --dependency org.springframework:spring-web
./gradlew dependencyInsight --configuration runtimeClasspath --dependency org.springframework:spring-webmvc
```

Check which versions actually resolve, which dependency brings them in, and which versions
are packaged or provided by your deployment. A web application can supply MVC through
`spring-boot-starter-web` or another dependency. Compare the resolved versions and enabled
features with the Spring notices above, including any separately resolved Spring WebFlux
dependencies. For Boot 2, also verify that the application and its dependencies do not
enable HTTP Invoker with untrusted input.

For the MVC records above, Spring publishes enterprise-only fixes on the same Framework
lines through 5.3.50 for Boot 2 and 6.2.20 for Boot 3. If you use enterprise patches, align
the Spring Framework modules with your supported Boot BOM and retest your application.
For the newer notices above, Spring Framework 7.0.9 is a public fix option through a
compatible Spring Boot upgrade. Treat that as a platform migration and validate the
application on the target Boot and Java versions. See the Spring notices in the table for
the fixed version and applicability of each advisory.

## Remaining release checks

The main branch requires Java 11 / Boot 2, Java 17 / Boot 3, Java 21 / all modules,
and Dependency Review. Check these results and the CodeQL findings on the release
candidate commit. The release workflow also checks that neither starter declares
`spring-webmvc` before publication.

The intended Maven artifact set is the parent, core, Redis, Mongo, both starters,
control-support, and Envoy (eight artifacts). Samples, testkit, and benchmarks are excluded
from publication. Verify Studio UI readiness in its own repository before a coordinated
release.

# FluxGate Core 0.7.0

[한국어](release-0.7.0.ko.md)

## Overview

FluxGate 0.7.0 adds a starter for Spring Boot 4, publishes the testkit, and deprecates the starter for Spring Boot 2.7. It contains every fix of 0.5.1 and nine [security fixes](#security-fixes) of its own. After a short DNS outage Redis no longer stays out of reach until a restart. That could happen in the Envoy service and in applications with Reactor Netty, for example through `WebClient`. The [changelog](../CHANGELOG.md) lists all changes.

**One number for FluxGate and Studio.** From this release on, FluxGate and [FluxGate Studio](https://github.com/OpenFluxGate/fluxgate-studio) share the first two numbers: use Studio 0.7.x with FluxGate 0.7.x. There is no FluxGate 0.6.0, because Studio had already used 0.6.0 and 0.6.1.

## Maven modules

Use group `io.github.openfluxgate` and version `0.7.0` for every module. An application needs one starter, the one that matches its Spring Boot version.

| Use | Artifact | Java |
| --- | --- | --- |
| Spring Boot 4.0, 4.1 and 4.2 (new) | `fluxgate-spring-boot4-starter` | 17+ |
| Spring Boot 3.5 | `fluxgate-spring-boot3-starter` | 17+ |
| Spring Boot 2.7 (deprecated) | `fluxgate-spring-boot2-starter` | 11+ |
| Rate-limit engine | `fluxgate-core` | 11+ |
| Rule storage | `fluxgate-mongo-adapter` | 11+ |
| Distributed counters | `fluxgate-redis-ratelimiter` | 11+ |
| Rule-change notifications | `fluxgate-control-support` | 11+ (Spring integration: 17+) |
| Tests of an application (new) | `fluxgate-testkit` | 11+ |
| Envoy authorization service | `fluxgate-envoy-extauth` | 17+ |
| Parent POM | `fluxgate` | |

```xml
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-spring-boot4-starter</artifactId>
    <version>0.7.0</version>
</dependency>
```

## Upgrading

- **From 0.5.1:** a rolling restart is enough. Raise all FluxGate modules of the application in one step, because a mix of 0.5.x and 0.7.0 modules can stop the application or its limits. The public API, the configuration properties and the data in Redis and MongoDB are unchanged, so both versions can run side by side. Check the next three points first.
- **A custom API key header:** the header of `fluxgate.ratelimit.identity.api-key-header` is no longer in the request context. A rule whose matcher names it no longer applies, so its requests pass without this limit, and your own `KeyResolver` or metrics recorder no longer finds it. Change such a rule as the Security section of the [changelog](../CHANGELOG.md) describes, and read the key with `context.getApiKey()` in the `KeyResolver`. It returns the key only when `fluxgate.ratelimit.identity.source` is `HEADERS` or `PRINCIPAL_THEN_HEADERS`. With the default, `PRINCIPAL`, it is null and the resolver still finds no key. Both values trust request headers as the identity, so read [when to use them](en/customization/request-context.md#the-most-important-use-authenticated-identity) first.
- **Patterns that end with `/*` or `/`** now also apply to a path with a slash at the end. `/files/*` limits `/files/` too, and a pattern such as `/files/` used to have no effect. Check the limits behind such patterns.
- **The Envoy service** no longer starts when the host of a route names a port. No request ever matched such a host. Remove the port. An exclude pattern in the encoded form, such as `/api/my%20file`, now also needs the readable form `/api/my file`.
- **From 0.5.0:** the same as from 0.5.1. Before that, go through the three checks at the top of the 0.5.1 section of the [changelog](../CHANGELOG.md).
- **From 0.3.x:** plan a maintenance window, because 0.5.0 changed the Redis key format. Follow the [0.5.0 release notes](release-0.5.0.md#upgrading-from-03x) and the checklist of the [migration guide](en/operations/migration-0.4.md#upgrade-checklist), with 0.7.0 in place of 0.5.0. With rules in MongoDB the application does not start until the collection has a new unique index. `X-User-Id` and `X-API-Key` no longer count as the identity by default, so limits per user or API key become limits per IP address. While Redis is down, limited requests are answered with 503 instead of passing.
- **Moving to Spring Boot 4:** replace `fluxgate-spring-boot3-starter` with `fluxgate-spring-boot4-starter`. If you use `@RateLimit`, also replace `spring-boot-starter-aop` with `spring-boot-starter-aspectj`. Annotations, properties, filter, aspect, health and metrics keep their names. `fluxgate-redis-ratelimiter` and `fluxgate-mongo-adapter` are optional dependencies of every starter, so declare the ones you use, also at 0.7.0: the Redis module of 0.5.x does not work with the Redis client of Boot 4.1 and 4.2. Remove `mongodb-driver-sync` if you declared it with a version of its own, because Boot 4 does not start with an older driver. Spring maintains Boot 4.0 until the end of 2026, so start a new application on 4.1 or 4.2. [Guide](../fluxgate-spring-boot4-starter/README.md)
- **Staying on Spring Boot 2.7:** apart from the points above the starter works as before, and it logs one warning at startup. The compiler reports `@RateLimit`, `@EnableFluxgateFilter` and `@EnableFluxgateAspect` as deprecated for removal, which stops a build that treats warnings as errors. [Timeline and migration](../fluxgate-spring-boot2-starter/README.md#deprecated-in-070)

## Security fixes

Nine fixes are in 0.7.0 only. The 0.5.x line receives no further fixes.

- A caller could pass a limit by writing the path of a request differently, for example `/shop;x/api/login` on Tomcat with the context path `/shop`, or `/api/../token` where a controller has a path variable. FluxGate now also reads the path as Spring MVC does. 0.5.0 and 0.5.1 are affected in six cases. The [changelog](../CHANGELOG.md) names them, and what helps until you upgrade. Releases up to 0.3.7 are always affected: one percent-encoded letter is enough there.
- The Envoy service compared routes and rules with the path as the client wrote it. Behind an Envoy that does not normalise paths, `/api/%6cogin` could pass a limit for `/api/login`, and behind every Envoy `/api/items%3Abatch` one for `/api/items:batch`. 0.5.0 and 0.5.1 are affected.
- An API key could be stored in clear when you named its header with `fluxgate.ratelimit.identity.api-key-header`, set `collect-headers: true` and put that header in `header-allowlist`.
- At `DEBUG` the Redis module logged whole bucket keys, and with them the API keys and user ids of the callers. Every earlier release is affected.
- At the default log level a warning showed `allowed-keys` and `denied-keys` entries with characters such as `+`, `/` or `=` nearly in full, also when the entry is an API key. 0.5.0 and 0.5.1 are affected.
- The logging MDC entry `referer` held the whole address of the calling page, which can carry a token or a session id. 0.5.1 and earlier releases are affected when the log format prints the MDC.
- A part of the Redis password appeared in the log when it held an unencoded `/`, `?` or `#`, on Spring Boot 2.7 also with an `@`, or when the address had no host. FluxGate now refuses such an address, which never worked. 0.5.0 and 0.5.1 are affected. Releases up to 0.3.7, and version 0.3.8 of the Redis module, log the whole password at every start, unless the address names a user and Control Support is not in use. If you come from one of them, delete its log files and change the password.
- The startup log could show the MongoDB password when it held an unencoded `/`. FluxGate refuses such an address too. 0.5.0 and 0.5.1 are affected.
- A warning of the Redis module could show the Redis password. This affects only applications that choose `RedisMode.STANDALONE` in code and pass more than one URI.

The Envoy service contains the Boot 3 starter and the Redis and MongoDB modules, so the points about the two passwords apply to it too.

Also look at your own `RequestContextCustomizer`: earlier guides showed one that copies a request header into the client IP or the user id, which lets a caller avoid its limits. The Security section of the [changelog](../CHANGELOG.md) says what to clean up in each case.

## What 0.8.0 removes

0.8.0 removes the Boot 2 starter and requires Java 17 for every module. Applications on Java 11 or Spring Boot 2.7 stay on 0.7.x, which receives fixes for FluxGate's own code for at least 90 days after 0.7.0. [Java 17 baseline](../GOVERNANCE.md#java-17-baseline-from-080)

## Checking the downloads

The release tag, the Maven Central files and the GitHub Release belong together: the release workflow publishes only from a tag signed with the pinned release key, and attaches build provenance, a software bill of materials and checksums. `gh attestation verify` checks a downloaded JAR. [Commands](../RELEASING.md#6-verify-the-github-release)

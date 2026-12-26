# FluxGate Roadmap

This roadmap lists what has shipped, what the next minor release contains and what follows it.
Items that have not shipped are not dated; they state intent, not commitments. Propose or discuss an item in
[GitHub Discussions](https://github.com/OpenFluxGate/fluxgate/discussions) or with the feature
request issue template. [CHANGELOG.md](CHANGELOG.md) is the record of what each release changed.

## Shipped

### 0.7.0 (2026-12-28)

0.7.0 is the release line for applications on a Spring Boot version that Spring still maintains.
From this version on, FluxGate and [FluxGate Studio](https://github.com/OpenFluxGate/fluxgate-studio)
share the first two numbers, so matching versions belong together. FluxGate has no 0.6.0, because
Studio had already used that number.

* **Spring Boot 4 starter** (`fluxgate-spring-boot4-starter`), tested with Boot 4.0, 4.1 and 4.2
  on Java 17, 21 and 25. Same annotations, properties, filter, aspect, health and metrics as the
  Boot 3 starter. [Guide](fluxgate-spring-boot4-starter/README.md)
* **Boot 2 starter deprecated**, with removal in 0.8.0 and a Java 17 baseline for every module
  announced. [Timeline and migration](fluxgate-spring-boot2-starter/README.md#deprecated-in-070)
* **Testkit on Maven Central**, depending only on `fluxgate-core`, with HTTP header assertions and
  a failing handler for store outages. [Testkit](fluxgate-testkit/README.md)
* Release integrity: the release workflow verifies the signed tag, and attaches build provenance
  and SBOM attestations next to the signed Maven Central artifacts.
* HTTPS address for the live API demo.

### 0.5.1 (2026-12-27)

* Fixes for token bucket waits, unpublished rules, calendar quotas, polling reloads and cluster
  connections with one node in the URI, with fewer Redis commands per request.
* The Boot 2 and Boot 3 starters test their MVC exception mapping without Spring MVC on the test
  classpath, which closes the seven test-scope advisory records accepted for 0.5.0.

### 0.5.0 (2026-11-20)

* Envoy Gateway external authorization (`fluxgate-envoy-extauth`): services in any language get
  FluxGate limits at the gateway, using the same engine and the MongoDB and Redis policies.
  [Guide](docs/en/guides/envoy-local-testing.md)
* Control Support (`fluxgate-control-support`): `@NotifyRuleChange`, `@NotifyFullReload` and the
  HMAC-signed Redis rule-change notifier.
* Published policies keep their counters by default; `resetCounters=true` starts a new counter
  epoch for the whole rule set.
* Opt-in `CompositeKeyEncoder` for length-framed custom identities.
* The starters register their own handler (`EngineBackedRateLimitHandler`), choose Redis or
  in-memory limiting with `fluxgate.ratelimit.mode`, fall back to memory during a Redis outage when
  asked to, and wrap every limiter call in retry and circuit breaker protection. Redis is no longer
  required at startup.
* Weighted requests (`cost-header`), trusted proxies, identity sources, `missing-key-behavior` and
  signed reload messages.
* The `fluxgate-testkit` API: in-memory handler, rule builders, JUnit 5 extension and assertions.

### 0.4 development line

There was no 0.4 release. This work was developed as the 0.4 line and is part of 0.5.0.

* Prometheus and Micrometer metrics, structured JSON logging with correlation IDs.
* Redis Cluster support, with cross-rule consumption in one Lua call when all keys share a slot,
  otherwise rule by rule with a refund.
* Sliding window, fixed window and calendar quotas (daily, weekly, monthly).
* Rule matching by path, method and header; scoped key prefixes.
* IETF `RateLimit-*` and `RateLimit-Policy` headers, legacy header sets and RFC 9457 problem
  responses with a configurable body template.
* Circuit breaker, retry and in-memory fallback; weighted `tryConsume(permits)`.
* Separate Boot 2 and Boot 3 starters, and a CycloneDX SBOM on every release.
* Rule management UI in [FluxGate Studio](https://github.com/OpenFluxGate/fluxgate-studio).

## Next: 0.8.0

* Remove the Boot 2 starter and the Java 11 sample.
* Raise every FluxGate module, including the core SDKs and the testkit, to Java 17.

## After 0.8.0

### Reactive stack

The next feature work. Both items build on the Boot 4 starter.

* **WebFlux `WebFilter`** for reactive applications. The same rules must give the same results as
  the servlet filter, the event loop must never block, `WAIT_FOR_REFILL` must wait with
  `Mono.delay` instead of a parked thread, and a slow store must time out into
  `failure-behavior`.
* **Spring Cloud Gateway filter** for limits at the gateway route level, with the same headers and
  problem responses as the servlet filter.
* Non-blocking Redis access (the Lettuce reactive client), which both of the above need.

### Operations

* **Bucket introspection and reset API**: read one caller's remaining tokens, and reset a single
  bucket from FluxGate Studio or automation without a rule-set reload.

### Under consideration

* Redis Sentinel connections ([#47](https://github.com/OpenFluxGate/fluxgate/issues/47)).
* Envoy and Kubernetes extensions ([#44](https://github.com/OpenFluxGate/fluxgate/issues/44)).
* gRPC `ServerInterceptor`.
* Formal multi-tenant isolation guarantees: documentation and tests showing that two tenants'
  buckets never mix, even with identical user IDs.

## Known Limitations Not Yet on the Roadmap

These limitations are real and acknowledged. They need significant redesign and no contributor has
committed to them yet:

* Strict cross-rule atomicity on Redis Cluster: when the keys of the matching rules hash to
  different slots, rules are charged one by one and refunded if a later rule rejects. The refund
  is not atomic with the charge. On a standalone Redis or within one slot all rules are evaluated
  in a single Lua call. Use one rule with multiple bands when strict atomicity matters on a
  cluster.
* Until the reactive stack work lands, the Java SDK is servlet based, and the servlet filter blocks
  a thread during `WAIT_FOR_REFILL`.

Contributions addressing any of the above are welcome.

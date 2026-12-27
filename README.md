# FluxGate

> [FluxGate 0.5.1](https://github.com/OpenFluxGate/fluxgate/releases/tag/v0.5.1) includes starters for Spring Boot 2.7 and 3. See the [changelog](CHANGELOG.md), the [0.5.0 release notes](docs/release-0.5.0.md) and the [Spring dependency notice for applications](docs/release-0.5.0-readiness.md#spring-dependency-notice). The next release, 0.7.0, adds a Spring Boot 4 starter and deprecates the Boot 2 starter ([roadmap](ROADMAP.md)).


[![Java](https://img.shields.io/badge/Java-11%2B-blue.svg)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-2.7%20%7C%203.5%20%7C%204-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Build](https://github.com/OpenFluxGate/fluxgate/actions/workflows/maven-ci.yml/badge.svg)](https://github.com/OpenFluxGate/fluxgate/actions)
[![Benchmark](https://img.shields.io/badge/Benchmark-Results-blueviolet.svg)](https://openfluxgate.github.io/fluxgate/benchmark/)
[![Admin UI](https://img.shields.io/badge/Admin%20UI-FluxGate%20Studio-orange.svg)](https://github.com/OpenFluxGate/fluxgate-studio)

English | [한국어](README.ko.md)

> **🚀 Live Demo** - Try FluxGate without installation:
>
> | Demo | Description | Link |
> |------|-------------|------|
> | **FluxGate Studio** | Admin UI for rate limit rule management | [Open Demo](https://studio.openfluxgate.org/) |
> | **FluxGate API** | Rate limiting API with Swagger UI | [Open Swagger](https://demo.openfluxgate.org/swagger-ui/index.html) |

**FluxGate** is a distributed rate limiting framework for Java applications. Built on top of [Bucket4j](https://github.com/bucket4j/bucket4j), it provides Redis-backed distributed rate limiting, MongoDB rule management, and Spring Boot integration.

<p align="center">
  <img src="https://github.com/user-attachments/assets/e131b90b-465b-4ff2-b47b-f49de4913bf2"
       alt="FluxGate: atomic rate limiting with Redis Lua (animated technical note)" width="600">
</p>

## Key Features

- **Distributed Rate Limiting** - Redis-backed token bucket algorithm with atomic Lua scripts
- **Multi-Band Support** - Multiple rate limit tiers (e.g., 100/sec + 1000/min + 10000/hour), evaluated all-or-nothing per rule
- **Three Algorithms** - `TOKEN_BUCKET` (default), `SLIDING_WINDOW` and `FIXED_WINDOW`, the last with calendar-aligned `DAILY` / `WEEKLY` / `MONTHLY` quotas in any time zone
- **Rule Matching** - A rule applies to requests selected by path patterns, HTTP methods and header conditions (these need [`collect-headers`](docs/en/customization/request-context.md#header-collection)), from MongoDB or from YAML (`fluxgate.ratelimit.rule-sets`)
- **Dynamic Rule Management** - Store and update rules in MongoDB without restart
- **Spring Boot Auto-Configuration** - Working out of the box; the starter provides the rate limit handler
- **In-Memory Mode** - `fluxgate.ratelimit.mode=IN_MEMORY` gives a single-instance limiter with no infrastructure
- **LimitScope-based Key Resolution** - Rate limit by IP, User ID, API Key, or custom composite keys
- **Composite Key Support** - Combine multiple identifiers (e.g., IP + User ID) for fine-grained control
- **WAIT_FOR_REFILL Policy** - Wait for token refill instead of immediate rejection
- **RequestContext Customization** - Override client IP, add custom attributes before rate limiting
- **Multiple Filters Support** - Configure multiple filters with different priorities via Java Config
- **Resilience** - Retry, circuit breaker, and an optional in-memory fallback when Redis is unreachable
- **Standard Rate Limit Headers** - Legacy `X-RateLimit-*` and IETF `RateLimit-*` families, RFC 9457 problem responses
- **Trusted Proxy Handling** - Forwarded client IP headers are honoured only from configured proxies
- **Production-Safe Design** - Redis server time (no clock drift), fail-closed defaults, bounded caches
- **Pluggable Architecture** - Easy to extend with custom handlers, response writers, and rule providers
- **Structured Logging** - JSON logging with correlation IDs for ELK/Splunk integration
- **Prometheus Metrics** - Built-in Micrometer integration, with a packaged Grafana dashboard and alert rules

## Architecture

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         FluxGate Architecture                           │
├─────────────────────────────────────────────────────────────────────────┤
│                                                                         │
│  ┌──────────────┐    ┌──────────────┐    ┌──────────────────────────┐   │
│  │   Client     │───▶│ Spring Boot  │───▶│   FluxGate Filter        │   │
│  │  Application │    │  Application │    │  (Auto Rate Limiting)    │  │
│  └──────────────┘    └──────────────┘    └───────────┬──────────────┘  │
│                                                      │                  │
│                      ┌───────────────────────────────┼───────────────┐  │
│                      │                               ▼               │  │
│                      │  ┌─────────────────────────────────────────┐  │  │
│                      │  │        FluxgateRateLimitHandler         │  │  │
│                      │  │  ┌─────────────┐  ┌──────────────────┐  │  │  │
│                      │  │  │ Engine      │  │   Your own       │  │  │  │
│                      │  │  │ Backed      │  │   handler        │  │  │  │
│                      │  │  │ (default)   │  │   (HTTP, custom) │  │  │  │
│                      │  │  └──────┬──────┘  └────────┬─────────┘  │  │  │
│                      │  └─────────┼──────────────────┼────────────┘  │  │
│                      │            │                  │               │  │
│                      └────────────┼──────────────────┼───────────────┘  │
│                                   │                  │                  │
│                                   ▼                  ▼                  │
│  ┌────────────────────────────────────┐    ┌────────────────────────┐   │
│  │             Redis                  │    │  Rate Limit Service    │  │
│  │  ┌──────────────────────────────┐  │    │  (fluxgate-sample-     │  │
│  │  │   Token Bucket State         │  │    │   redis on port 8082)  │  │
│  │  │   (Lua Script - Atomic)      │  │◀───│                        │  │
│  │  └──────────────────────────────┘  │    └────────────────────────┘  │
│  └────────────────────────────────────┘                                 │
│                                                                         │
│  ┌────────────────────────────────────┐                                 │
│  │           MongoDB                  │                                 │
│  │  ┌──────────────────────────────┐  │                                 │
│  │  │   Rate Limit Rules           │  │                                 │
│  │  │   (Dynamic Configuration)    │  │                                 │
│  │  └──────────────────────────────┘  │                                 │
│  └────────────────────────────────────┘                                 │
│                                                                         │
└─────────────────────────────────────────────────────────────────────────┘
```

For Java SDK integration, the filter (or the `@RateLimit` aspect) builds a
`RequestContext`, hands it to a `FluxgateRateLimitHandler`, and the library's default handler
delegates to `RateLimitEngine`, which resolves the rule set and calls a `RateLimiter`. See
[docs/en/architecture/README.md](docs/en/architecture/README.md) for the full walk-through. Envoy integration uses `fluxgate-envoy-extauth` as an external
authorization service: Envoy calls Java FluxGate, which reads policy from MongoDB and consumes
quota in Redis. Envoy forwards an allowed request to the application; the application can use
Java, Go, Rust, or another language. MongoDB and Redis are not request-forwarding hops.

## Modules

| Module | Description |
|--------|-------------|
| **fluxgate-core** | Core rate limiting engine, SPIs, and Bucket4j in-memory limiter |
| **fluxgate-redis-ratelimiter** | Redis-backed distributed rate limiter with Lua scripts |
| **fluxgate-mongo-adapter** | MongoDB adapter for dynamic rule management |
| **fluxgate-spring-boot4-starter** | Boot 4.0.10, 4.1.3 and 4.2.0, Java 17, Servlet 6.1. [Setup](fluxgate-spring-boot4-starter/README.md) |
| **fluxgate-spring-boot3-starter** | Spring Boot 3.x auto-configuration (Java 17+, jakarta.servlet) |
| **fluxgate-spring-boot2-starter** | **Deprecated in 0.7.0, removed in 0.8.0.** Spring Boot 2.7.x auto-configuration (Java 11+, `javax.servlet`). Equivalent feature set; **requires Spring Boot 2.7.x** ([migration](fluxgate-spring-boot2-starter/README.md#deprecated-in-070)) |
| **fluxgate-control-support** | Control-plane helpers: `@NotifyRuleChange` / `@NotifyFullReload` and the Redis rule-change notifier |
| **fluxgate-testkit** | Test-scope library for applications: in-memory handler, rule builders, JUnit 5 extension, HTTP header assertions and fault injection. Published from 0.7.0; depends only on `fluxgate-core` ([README](fluxgate-testkit/README.md)) |
| **fluxgate-integration-tests** | MongoDB and Redis end-to-end tests of the SDK (not published) |
| **fluxgate-benchmarks** | JMH benchmarks (not published) |
| **fluxgate-envoy-extauth** | Envoy Gateway external authorization service using the existing engine and MongoDB/Redis adapters |
| **fluxgate-samples** | Sample applications demonstrating various use cases |

This repository owns the rate limiting engine, MongoDB/Redis adapters, Spring Boot starters and the optional `fluxgate-envoy-extauth` service. The starters and adapters are application libraries and the testkit is their test-scope companion; the integration tests, benchmarks and samples support development. These Maven modules do not each require a separate service deployment. The separate [FluxGate Studio repository](https://github.com/openfluxgate/fluxgate-studio) owns the admin API and web UI. Local Git worktrees are development checkouts, not additional modules or release contents.

## Quick Start

To enforce limits on Java, Go or Rust services at a Kubernetes Gateway, follow the [Envoy Gateway integration and local testing guide](docs/en/guides/envoy-local-testing.md). Connect the existing FluxGate authorization service and check allowed requests, authentication rejection and quotas on Docker Desktop.

Two paths: **Path A** runs an in-memory limiter without external stores, suitable for a first demo
or a single-instance service. **Path B** adds Redis for
distributed, multi-instance rate limiting, and an optional MongoDB step for dynamic rule
management without restarts.

### Prerequisites

- Java 17+ and Maven 3.8+ (Path A)
- An existing Spring Boot web application; the example below adds its `/api/hello` controller.
- For Java 11 and Spring Boot 2.7, use the [Boot 2 starter](https://central.sonatype.com/artifact/io.github.openfluxgate/fluxgate-spring-boot2-starter/0.5.1). It is deprecated in 0.7.0 and removed in 0.8.0, which also makes Java 17 the minimum for every FluxGate module. See [Boot 2 deprecation](fluxgate-spring-boot2-starter/README.md#deprecated-in-070).
- For Spring Boot 4.0, 4.1 or 4.2, use the Boot 4 starter from 0.7.0. See [Spring Boot 4](#spring-boot-4).
- Docker (Path B, to start Redis/MongoDB)

Add the [Boot 3 starter from Maven Central](https://central.sonatype.com/artifact/io.github.openfluxgate/fluxgate-spring-boot3-starter/0.5.1) to your application's `pom.xml` as shown below.
Use group `io.github.openfluxgate` and version `0.5.1` for the starter and any FluxGate adapters.
The Spring compatibility and pending LTS security boundary are documented in the
[support matrix](GOVERNANCE.md#supported-spring-boot-and-java-matrix) and
[security policy](SECURITY.md#support-scope-of-05x).

#### Spring Boot 4

From 0.7.0, Spring Boot 4 applications use `fluxgate-spring-boot4-starter`. It needs Java 17 or
later and is tested with Boot 4.0.10, 4.1.3 and 4.2.0 on JDK 17, 21 and 25. It offers the same
annotations, properties, filter, aspect, health and metrics as the Boot 3 starter, so moving from
Boot 3 means replacing the starter coordinate. If you use `@RateLimit`, also replace
`spring-boot-starter-aop` with `spring-boot-starter-aspectj`. Use one FluxGate starter per
application.

```xml
<!-- Spring Boot 4.x (Java 17+) -->
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-spring-boot4-starter</artifactId>
    <version>0.7.0</version>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-webmvc</artifactId>
</dependency>
```

The Redis and MongoDB modules are optional dependencies of every starter, so Maven does not add
them for you: declare `fluxgate-redis-ratelimiter` or `fluxgate-mongo-adapter` yourself when you use
them. Until 0.7.0 is on Maven Central, install the starter from this repository with
`./mvnw -pl fluxgate-spring-boot4-starter -am install -DskipTests` and use `0.7.0-SNAPSHOT`.
[Boot 4 starter guide](fluxgate-spring-boot4-starter/README.md)

---

### Path A — In-Memory (no infrastructure required)

Apply these steps to a Spring Boot 3 web application. On Spring Boot 4 use the two dependencies
above instead of step A-1 and of the starter in B-2; the other steps are the same.
The running app needs no Redis or MongoDB and enforces a 5-requests-per-minute limit per client IP.

#### A-1. Add the dependency

```xml
<!-- Spring Boot 3.x (Java 17+) -->
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-spring-boot3-starter</artifactId>
    <version>0.5.1</version>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-web</artifactId>
</dependency>
```

#### A-2. Configure `application.yml`

```yaml
# application.yml
fluxgate:
  redis:
    enabled: false          # no Redis needed
  ratelimit:
    mode: IN_MEMORY         # per-instance token bucket (fine for one process)
    default-rule-set-id: api-limits
    include-patterns:
      - /api/**
    exclude-patterns:
      - /actuator/**
  reload:
    enabled: false          # no hot-reload needed in this mode
```

#### A-3. Enable the filter and define rules

```java
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.fluxgate.core.config.LimitScope;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.config.RateLimitRule;
import org.fluxgate.core.key.LimitScopeKeyResolver;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.core.spi.RateLimitRuleSetProvider;
import org.fluxgate.spring.annotation.EnableFluxgateFilter;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootApplication
@RestController
@EnableFluxgateFilter                          // activates the rate-limit filter
public class MyApplication {

    public static void main(String[] args) {
        SpringApplication.run(MyApplication.class, args);
    }

    @GetMapping("/api/hello")
    public String hello() {
        return "hello";
    }

    @Bean
    public RateLimitRuleSetProvider ruleSetProvider() {
        RateLimitRule rule = RateLimitRule.builder("per-ip")
            .scope(LimitScope.PER_IP)
            .ruleSetId("api-limits")
            .addBand(RateLimitBand.builder(Duration.ofMinutes(1), 5)
                .label("5-per-60s")
                .build())
            .build();

        RateLimitRuleSet ruleSet = RateLimitRuleSet.builder("api-limits")
            .rules(List.of(rule))
            .keyResolver(new LimitScopeKeyResolver())  // required
            .build();

        return id -> "api-limits".equals(id) ? Optional.of(ruleSet) : Optional.empty();
    }
}
```

#### A-4. See it in action

Start the application, then run:

```bash
for i in $(seq 1 7); do
    printf "Request %d: " $i
    curl -s -w "HTTP %{http_code}\n" -o /tmp/body_$i.txt http://localhost:8080/api/hello
done

# Expected output (5-request/min limit):
# Request 1: HTTP 200
# Request 2: HTTP 200
# Request 3: HTTP 200
# Request 4: HTTP 200
# Request 5: HTTP 200
# Request 6: HTTP 429     ← rate limited
# Request 7: HTTP 429
```

The 429 response includes standard rate limit headers and an RFC 9457 problem body:

```
HTTP/1.1 429
X-RateLimit-Limit: 5
X-RateLimit-Remaining: 0
X-RateLimit-Reset: <epoch-seconds>
RateLimit-Limit: 5
RateLimit-Remaining: 0
RateLimit-Reset: 60
RateLimit-Policy: 5;w=60
Retry-After: 12
Content-Type: application/problem+json;charset=UTF-8

{"type":"about:blank","title":"Too Many Requests","status":429,
 "detail":"Rate limit exceeded, retry after 12 seconds","retryAfterMillis":11923}
```

> **Verified** — the output above was captured against a running application with this
> configuration. The numbers you see depend on your rule.

---

### Path B — Redis (distributed, production-grade)

#### B-1. Start Redis

```bash
git clone --depth 1 --branch v0.5.1 https://github.com/OpenFluxGate/fluxgate.git
cd fluxgate
# docker/infra/redis-standalone.yml ships with the project (ports bind to 127.0.0.1 only)
docker compose -f docker/infra/redis-standalone.yml up -d
```

#### B-2. Add dependencies

```xml
<!-- Boot 3 starter -->
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-spring-boot3-starter</artifactId>
    <version>0.5.1</version>
</dependency>
<!-- Redis rate limiter (Lua-based, atomic) -->
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-redis-ratelimiter</artifactId>
    <version>0.5.1</version>
</dependency>
```

#### B-3. Configure `application.yml`

Keep the programmatic `ruleSetProvider` bean from Path A-3, or switch to MongoDB for
dynamic rules (see below). In the yml, enable Redis and change `mode` to `AUTO`. `IN_MEMORY` from
Path A would keep the limits in each instance:

```yaml
fluxgate:
  redis:
    enabled: true
    uri: redis://localhost:6379
  ratelimit:
    mode: AUTO              # uses Redis when enabled, in-memory fallback otherwise
    default-rule-set-id: api-limits
    failure-behavior: DENY
    missing-rule-behavior: DENY
    include-patterns:
      - /api/**
    exclude-patterns:
      - /actuator/**
```

#### B-4 (optional) — Dynamic rules via MongoDB

Skip this step if a programmatic `ruleSetProvider` bean is enough.

```bash
# Start MongoDB (credentials match docker/infra/mongo.yml)
docker compose -f docker/infra/mongo.yml up -d
```

Add the MongoDB adapter:

```xml
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-mongo-adapter</artifactId>
    <version>0.5.1</version>
</dependency>
```

Add MongoDB config to `application.yml`:

```yaml
fluxgate:
  mongo:
    enabled: true
    # credentials from docker/infra/mongo.yml — change these in any real deployment
    uri: mongodb://fluxgate:fluxgate123@localhost:27017/fluxgate?authSource=admin
    database: fluxgate
    ddl-auto: create        # creates indexes on first start
```

**Seed the rule set** (until a matching rule exists, every request is answered with 503, because
`missing-rule-behavior` is `DENY`):

```bash
# Using mongosh (install from https://www.mongodb.com/try/download/shell)
mongosh "mongodb://fluxgate:fluxgate123@localhost:27017/fluxgate?authSource=admin" --eval '
db.rate_limit_rules.insertOne({
  id: "per-ip",
  name: "Default IP rule",
  enabled: true,
  ruleSetId: "api-limits",
  scope: "PER_IP",
  keyStrategyId: "ip",
  onLimitExceedPolicy: "REJECT_REQUEST",
  bands: [{ capacity: NumberLong(10), windowSeconds: NumberLong(60) }]
})
'
```

Or use the programmatic seeder in `fluxgate-samples/fluxgate-sample-mongo` (see
[samples/README](fluxgate-samples/README.md)). It creates the rule set `api-gateway-rules`, so set
`default-rule-set-id` to that id. Its limits are higher than the one in step B-6.

#### B-5. Enable the filter

Same `@EnableFluxgateFilter` annotation as in step A-3. When the MongoDB adapter is on
the classpath and `fluxgate.mongo.enabled=true`, the starter wires `MongoRuleSetProvider`
automatically — no `ruleSetProvider` bean needed.

#### B-6. Test

The seeded rule permits 10 requests per minute for one IP. Send 12 requests within that minute
to see HTTP 429, using the same endpoint as Path A-4:

```bash
for i in $(seq 1 12); do
  curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8080/api/hello
done
```

Limits are shared across every instance using the same Redis. Existing bucket state or elapsed
refill time can change the exact number of successful responses.

---

### Notes on `include-patterns` and hot reload

`include-patterns`, `exclude-patterns`, `filter-order`, and `default-rule-set-id` in
`application.yml` take precedence over the matching `@EnableFluxgateFilter` attribute.
Note that `/*` matches a **single** path segment; use `/**` for nested paths.

FluxGate's auto-configuration is fail-closed by default (`failure-behavior: DENY`,
`missing-rule-behavior: DENY`): a limiter failure or a missing rule set is answered with
**503 Service Unavailable**, not 429, because the client did not send too many requests. Forwarded client IP headers are ignored unless
`fluxgate.ratelimit.trust-client-ip-header=true` is set; when you enable that, also list
trusted proxy CIDRs in `fluxgate.ratelimit.trusted-proxies`.

For tests, `fluxgate-testkit` packages in-memory wiring behind `FluxgateInMemoryExtension`
and `FluxgateTestRules`, plus header assertions and a failing handler for the HTTP answer — see
[fluxgate-testkit/README.md](fluxgate-testkit/README.md). Add
`io.github.openfluxgate:fluxgate-testkit:0.7.0` in test scope. Use 0.7.0 or later: the `0.1.0` and
`0.1.1` artifacts on Maven Central are empty JARs. The in-memory limiter matches Redis for token
bucket decisions but only approximates sliding and fixed windows; the
[testkit README](fluxgate-testkit/README.md#in-memory-and-redis) lists the differences.

## Deployment Patterns

### Pattern 1: Direct Redis Access

Best for simple deployments where each application instance connects directly to Redis.

```
┌─────────────┐     ┌─────────────┐
│   App #1    │────▶│             │
├─────────────┤     │    Redis    │
│   App #2    │────▶│             │
├─────────────┤     │             │
│   App #N    │────▶│             │
└─────────────┘     └─────────────┘
```

### Pattern 2: HTTP API Mode (Centralized)

Best for microservices architecture where you want a dedicated rate limiting service.
FluxGate does not ship an HTTP handler; the client side is a
`FluxgateRateLimitHandler` you write, as demonstrated by
`fluxgate-samples/fluxgate-sample-filter`'s `HttpRateLimitHandler`.

```
┌─────────────┐     ┌─────────────────┐     ┌─────────────┐
│   App #1    │────▶│                 │     │             │
├─────────────┤     │  Rate Limit     │────▶│    Redis    │
│   App #2    │────▶│  Service (8082) │     │             │
├─────────────┤     │                 │     │             │
│   App #N    │────▶│                 │     │             │
└─────────────┘     └─────────────────┘     └─────────────┘
```

```java
@SpringBootApplication
@EnableFluxgateFilter(handler = HttpRateLimitHandler.class)
public class ClientApplication { }
```

```yaml
# Client application configuration. fluxgate.api.url is read by the sample handler,
# not by the library.
fluxgate:
  api:
    url: http://rate-limit-service:8082
```

## Sample Applications

| Sample | Port | Description |
|--------|------|-------------|
| **fluxgate-sample-standalone-java21** | 8085 | Full stack with direct MongoDB + Redis integration, plus the `@RateLimit` aspect |
| **fluxgate-sample-standalone-java11** | 8085 | The same stack on Java 11 / Spring Boot 2.7; removed with the Boot 2 starter in 0.8.0 |
| **fluxgate-sample-redis** | 8082 | Rate limit service with Redis backend |
| **fluxgate-sample-mongo** | 8081 | Rule management with MongoDB |
| **fluxgate-sample-filter** | 8083 | Client app with auto rate limiting filter over HTTP |
| **fluxgate-sample-api** | 8080 | REST API for rate limit checking |

### Running Samples

To run the samples from source, build the whole project (needs JDK 21) or install each sample and its dependencies
(`-pl <sample> -am`). See [Build Once](fluxgate-samples/README.md#build-once) for the JDK each
sample needs.

```bash
# Install the modules the two samples below need (JDK 17+)
./mvnw -B install -DskipTests -pl fluxgate-samples/fluxgate-sample-redis,fluxgate-samples/fluxgate-sample-filter -am

# Start infrastructure (local development only; ports bind to 127.0.0.1)
docker compose -f docker/infra/redis-standalone.yml -f docker/infra/mongo.yml up -d

# Start rate limit service
./mvnw spring-boot:run -pl fluxgate-samples/fluxgate-sample-redis

# Start client application (in another terminal)
./mvnw spring-boot:run -pl fluxgate-samples/fluxgate-sample-filter

# Test rate limiting
curl http://localhost:8083/api/hello
```

## Configuration Reference

All defaults below are the values in `FluxgateProperties` and
`FluxgateResilienceProperties`. The Spring Boot 3 starter's
[README](fluxgate-spring-boot3-starter/README.md) documents each key in detail.

### Redis and MongoDB

| Property | Default | Description |
|----------|---------|-------------|
| `fluxgate.redis.enabled` | `false` | Enable the Redis rate limiter |
| `fluxgate.redis.uri` | `redis://localhost:6379` | Redis connection URI. For a cluster, several URIs separated by commas, each with its own scheme: `redis://node1:6379,redis://node2:6379`. The user name and password of the first one are used for every node |
| `fluxgate.redis.mode` | `auto` | `standalone`, `cluster`, or `auto` (cluster when the URI lists several nodes). `cluster` with one node needs a real Redis Cluster whose announced addresses the application can reach |
| `fluxgate.redis.timeout-ms` | `5000` | Command timeout |
| `fluxgate.redis.fail-fast` | `false` | Fail application startup when Redis is unreachable. Default connects lazily and reconnects in the background |
| `fluxgate.redis.max-bucket-ttl` | `7d` | Upper bound on the TTL of `TOKEN_BUCKET` and `SLIDING_WINDOW` buckets. Bounds how much Redis memory a forged-identity caller can pin down with a long window |
| `fluxgate.mongo.enabled` | `false` | Enable the MongoDB adapter |
| `fluxgate.mongo.uri` | `mongodb://localhost:27017/fluxgate` | MongoDB connection URI. For authenticated instances use `mongodb://user:pass@host:27017/db?authSource=admin` (see Quick Start for the docker/infra/mongo.yml credentials). In the user name and the password, `/`, `?`, `%`, `:` and `@` must be percent-encoded (`%2F`, `%3F`, `%25`, `%3A`, `%40`). In production, add timeouts to the URI ([Limitations](#limitations)) |
| `fluxgate.mongo.database` | `fluxgate` | MongoDB database name |
| `fluxgate.mongo.rule-collection` | `rate_limit_rules` | Collection holding rate limit rules |
| `fluxgate.mongo.event-collection` | _(unset)_ | Collection for rate limit events (optional) |
| `fluxgate.mongo.ddl-auto` | `validate` | `validate` or `create` (see below) |
| `fluxgate.mongo.event-retention` | `30d` | TTL index on the event collection. `0` creates none, and you manage retention yourself. An index that already exists keeps its period, see [how to change it](SECURITY.md#data-protection-in-metrics-and-events) |

### Rate limiting

| Property | Default | Description |
|----------|---------|-------------|
| `fluxgate.ratelimit.enabled` | `true` | Master switch. `false` registers neither the filter nor the aspect |
| `fluxgate.ratelimit.mode` | `AUTO` | `AUTO` (Redis when enabled, else in-memory), `REDIS`, `IN_MEMORY` |
| `fluxgate.ratelimit.default-rule-set-id` | _(unset)_ | Rule set applied when nothing else selects one. No default value |
| `fluxgate.ratelimit.failure-behavior` | `DENY` | `DENY` (503) or `ALLOW` when the limiter itself fails. A rule set that cannot be built is a configuration error and answers 503 under either value |
| `fluxgate.ratelimit.missing-rule-behavior` | `DENY` | `DENY` or `ALLOW` when no rule set is found |
| `fluxgate.ratelimit.missing-key-behavior` | `FALLBACK_TO_IP` | `FALLBACK_TO_IP` or `REJECT` when a scope's value is absent |
| `fluxgate.ratelimit.identity.source` | `PRINCIPAL` | `PRINCIPAL`, `HEADERS`, or `PRINCIPAL_THEN_HEADERS`. The two header sources are an explicit opt-in for a trusted proxy and log a WARN at startup. The effective value is logged once at startup |
| `fluxgate.ratelimit.identity.user-id-header` | `X-User-Id` | Trusted header carrying the user id, read only when the source uses headers |
| `fluxgate.ratelimit.identity.api-key-header` | `X-API-Key` | Trusted header carrying the API key, read only when the source uses headers |
| `fluxgate.ratelimit.include-patterns` | _(unset, effective `/**`)_ | Paths to rate limit. Falls back to `@EnableFluxgateFilter#includePatterns()`, then all paths |
| `fluxgate.ratelimit.exclude-patterns` | _(unset)_ | Paths to skip. Falls back to `@EnableFluxgateFilter#excludePatterns()` |
| `fluxgate.ratelimit.case-sensitive-patterns` | `true` | Whether include/exclude matching is case sensitive |
| `fluxgate.ratelimit.filter-order` | _(unset, effective `1`)_ | Filter order. Falls back to `@EnableFluxgateFilter#filterOrder()`, which is `1` |
| `fluxgate.ratelimit.client-ip-header` | `X-Forwarded-For` | Forwarding header inspected when trusted |
| `fluxgate.ratelimit.trust-client-ip-header` | `false` | Whether the forwarding header may override `remoteAddr` |
| `fluxgate.ratelimit.trusted-proxies` | `[]` | IPs or CIDR blocks allowed to set the forwarding header. Configure this whenever `trust-client-ip-header=true`: an empty list uses the right-most hop (harder to forge than the left-most client-supplied value), or the remote address when that hop is not an IP address, and logs one startup WARN |
| `fluxgate.ratelimit.collect-headers` | `false` | Copy allow-listed request headers into `RequestContext`. Rules with `header-equals` or `header-present` need it |
| `fluxgate.ratelimit.header-allowlist` | `[]` | Header names that may be copied (case-insensitive) |
| `fluxgate.ratelimit.log-query-string` | `false` | Keep query strings in the logging MDC, of the request and of the page in its `Referer` header. When `false`, the `Referer` is cut at the first `?`, `#` or `;` |
| `fluxgate.ratelimit.cost-header` | _(unset)_ | Header carrying the request cost in permits. A cost above the capacity of a matching band is answered with 429 (no `Retry-After`) and never counts against the circuit breaker |
| `fluxgate.ratelimit.max-cost` | `1000` | Upper bound applied to `cost-header`. Must be **> 0** when `cost-header` is set; a `0` typo used to mean "unlimited" |
| `fluxgate.ratelimit.rule-sets` | `[]` | Rule sets defined in YAML. They are tried first; an id not defined in YAML falls back to MongoDB (or your own provider). Schema: [YAML rule sets guide](docs/en/guides/yaml-rule-sets.md) |
| `fluxgate.ratelimit.fail-on-missing-handler` | `false` | `true` fails startup (`MissingConfigurationException`) instead of starting without limits: when a limiter has no rule set provider (Redis enabled or `fluxgate.ratelimit.mode` set), and when the filter or the aspect has no `FluxgateRateLimitHandler` at all — including the default configuration with no rule source. `false` logs an ERROR or WARN and applies `failure-behavior` |
| `fluxgate.ratelimit.include-headers` | `true` | Master switch over both rate limit header families |
| `fluxgate.ratelimit.response.include-legacy-headers` | `true` | Write `X-RateLimit-Limit/Remaining/Reset` |
| `fluxgate.ratelimit.response.include-standard-headers` | `true` | Write `RateLimit-Limit/Remaining/Reset/Policy` |
| `fluxgate.ratelimit.response.content-type` | `application/problem+json` | 429 content type (`;charset=UTF-8` is appended) |
| `fluxgate.ratelimit.response.body-template` | _(unset)_ | Replaces the problem document. Placeholders: `{status}`, `{retryAfterSeconds}`, `{retryAfterMillis}`, `{remaining}`, `{limit}`. Also renders the 503 (with `{status}` = 503, unknown values `-1`) unless `unavailable-body-template` is set |
| `fluxgate.ratelimit.response.unavailable-body-template` | _(unset: `body-template`)_ | Body of the 503 sent when rate limiting is unavailable or not configured; same placeholders |
| `fluxgate.ratelimit.fallback.mode` | `NONE` | `IN_MEMORY` keeps per-instance limits while Redis is down |
| `fluxgate.ratelimit.fallback.max-buckets` | `100000` | Fallback bucket cache size |
| `fluxgate.ratelimit.fallback.expire-after-access` | `1h` | Fallback bucket idle expiry |
| `fluxgate.ratelimit.wait-for-refill.enabled` | unset (`null`) | A rule's WAIT_FOR_REFILL policy waits only when this is `true`. `@RateLimit(waitForRefill = true)` waits unless this is explicitly `false` |
| `fluxgate.ratelimit.wait-for-refill.max-wait-time-ms` | `5000` | Maximum time a request may wait; also caps `@RateLimit(maxWaitTimeMs)`. Waiting blocks a worker thread — prefer 429 + `Retry-After` |
| `fluxgate.ratelimit.wait-for-refill.max-concurrent-waits` | `50` | Maximum requests waiting at once, across the application |
| `fluxgate.ratelimit.filter-enabled` | `false` | **Deprecated and inert.** Use `fluxgate.ratelimit.enabled` |

### Metrics, health and hot reload

| Property | Default | Description |
|----------|---------|-------------|
| `fluxgate.metrics.enabled` | `true` | Enable Micrometer metrics |
| `fluxgate.metrics.include-endpoint` | `true` | Add the `endpoint` tag |
| `fluxgate.metrics.endpoint-normalization` | `true` | Replace numeric/UUID/24-hex path segments with `{id}` |
| `fluxgate.metrics.max-endpoint-tags` | `1000` | Cap on distinct `endpoint` tag values |
| `fluxgate.actuator.health.enabled` | `true` | Register the `fluxgate` health indicator |
| `fluxgate.actuator.health.degraded-http-status` | `503` | HTTP status for the custom `DEGRADED` health status. `0` or negative adds no mapping (Spring Boot then answers 200). Spring Boot's own `DOWN` / `OUT_OF_SERVICE` = 503 defaults are kept, and your own `management.endpoint.health.status.http-mapping` entries win |
| `fluxgate.actuator.health.include-endpoint-details` | `false` | Include `host:port`, cluster node counts and failure messages in the health payload. Turn on only behind `show-details=when_authorized` |
| `fluxgate.reload.enabled` | `true` | Enable hot reload of rule sets |
| `fluxgate.reload.strategy` | `AUTO` | `AUTO`, `POLLING`, `PUBSUB`, `NONE` |
| `fluxgate.reload.cache.ttl` | `5m` | Rule cache TTL |
| `fluxgate.reload.cache.max-size` | `1000` | Rule cache size |
| `fluxgate.reload.cache.negative-ttl` | `5s` | How long a "rule set does not exist" answer is cached (`0` disables) |
| `fluxgate.reload.polling.interval` | `30s` | Polling interval |
| `fluxgate.reload.polling.initial-delay` | `10s` | Delay before the first poll |
| `fluxgate.reload.pubsub.channel` | `fluxgate:rule-reload` | Pub/Sub channel |
| `fluxgate.reload.pubsub.retry-on-failure` | `true` | Retry the Pub/Sub subscription when it fails |
| `fluxgate.reload.pubsub.retry-interval` | `5s` | Interval between subscription retries |
| `fluxgate.reload.pubsub.backstop-polling-interval` | `60s` | Polling backstop behind Pub/Sub (`0` disables) |
| `fluxgate.reload.pubsub.secret` | _(unset)_ | Shared HMAC-SHA256 secret, required for Pub/Sub: without it `AUTO` falls back to polling (WARN) and an explicit `PUBSUB` fails startup. Every reload message without a valid signature — the legacy `"*"` included — is WARNed and ignored. Must equal the control plane's `fluxgate.control.secret` |
| `fluxgate.reload.pubsub.allow-unsigned` | `false` | Development escape hatch: start without `secret` and obey unsigned messages (WARN at startup). Ignored when `secret` is set |
| `fluxgate.reload.pubsub.accept-legacy-signed` | `true` | Accept signed schema version 1 messages (no nonce, no channel binding) from pre-0.4 publishers; the first one accepted is logged at WARN. Set to `false` once every publisher signs version 2. Only applied when `secret` is set |
| `fluxgate.reload.pubsub.max-message-age` | `60s` | How old a signed message may be before it is ignored (replay window); a nonce already seen inside the window is ignored too. Only applied when `secret` is set. Was `5m` in the property before 0.4.0 |

### Resilience

| Property | Default | Description |
|----------|---------|-------------|
| `fluxgate.resilience.retry.enabled` | `true` | Retry failed limiter calls |
| `fluxgate.resilience.retry.max-attempts` | `3` | Total attempts |
| `fluxgate.resilience.retry.initial-backoff` | `100ms` | First backoff |
| `fluxgate.resilience.retry.multiplier` | `2.0` | Backoff multiplier |
| `fluxgate.resilience.retry.max-backoff` | `2s` | Backoff cap |
| `fluxgate.resilience.retry.jitter-factor` | `0.2` | ±20% jitter on the capped backoff |
| `fluxgate.resilience.retry.retry-on-timeout` | `false` | Whether timeouts are retried |
| `fluxgate.resilience.circuit-breaker.enabled` | `true` | Enable the circuit breaker. Retry alone triples the load on a failing dependency with nothing to stop it |
| `fluxgate.resilience.circuit-breaker.sliding-window-size` | `20` | Calls in the failure-rate window |
| `fluxgate.resilience.circuit-breaker.failure-rate-threshold` | `50` | Percent of failures that opens the circuit |
| `fluxgate.resilience.circuit-breaker.minimum-number-of-calls` | `10` | Calls required before the rate is evaluated |
| `fluxgate.resilience.circuit-breaker.failure-threshold` | _(unset)_ | Legacy consecutive-failure threshold, applied only when set |
| `fluxgate.resilience.circuit-breaker.wait-duration-in-open-state` | `30s` | Time before a half-open trial |
| `fluxgate.resilience.circuit-breaker.permitted-calls-in-half-open-state` | `3` | Concurrent trial calls allowed |
| `fluxgate.resilience.circuit-breaker.fallback` | `FAIL_OPEN` | **Deprecated and inert.** Behaviour comes from the fallback you pass |

### Control plane (`fluxgate-control-support`)

For an application of yours that edits the rules. It tells the data planes about a change over Redis
Pub/Sub, so they do not wait for the next poll. [FluxGate Studio](https://github.com/OpenFluxGate/fluxgate-studio)
does this for you.

```xml
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-control-support</artifactId>
    <version>0.5.1</version>
</dependency>
```

```java
@NotifyRuleChange(ruleSetId = "#ruleSetId")
public void updateRules(String ruleSetId, List<RateLimitRule> rules) {
    // Save the rules. The notification follows when this method returns.
}
```

```yaml
fluxgate:
  control:
    redis:
      uri: redis://localhost:6379
    secret: ${FLUXGATE_RELOAD_SECRET}   # same value as fluxgate.reload.pubsub.secret in the services
```

The annotations `@NotifyRuleChange` and `@NotifyFullReload` need Java 17 and AspectJ
(`spring-boot-starter-aop`, without it the application does not start), and are tested with Spring
Boot 3.5. Without Spring, from Java 11 on, create a `RedisRuleChangeNotifier` and call it yourself.

The notifier is created only when `fluxgate.control.redis.uri` is set explicitly.

| Property | Default | Description |
|----------|---------|-------------|
| `fluxgate.control.redis.uri` | `redis://localhost:6379` | Redis the notifications are published to (for a cluster, several URIs separated by commas, each with its own `redis://`). Setting it activates the notifier |
| `fluxgate.control.redis.channel` | `fluxgate:rule-reload` | Pub/Sub channel. Must equal the data plane's `fluxgate.reload.pubsub.channel`: a message signed for another channel is ignored |
| `fluxgate.control.redis.timeout` | `5s` | Connection timeout |
| `fluxgate.control.source` | `fluxgate-control` | Source identifier carried in each message |
| `fluxgate.control.secret` | _(unset)_ | HMAC-SHA256 signing secret, required: the notifier refuses to start without it. Must equal the data plane's `fluxgate.reload.pubsub.secret` |
| `fluxgate.control.allow-unsigned` | `false` | Development escape hatch: publish unsigned when no `secret` is set (WARN). Ignored when `secret` is set |

Messages are published after the surrounding transaction commits (and not at all on rollback).
Roll out data planes before control planes: messages are schema version 2, and a data plane that
only knows version 1 drops them until its polling backstop catches up.

Against a standalone Redis the notifier reports how many subscribers received each message and logs
one WARN when nobody did (usually a channel mismatch). In Redis Cluster a `PUBLISH` reply counts only
the subscribers on the node that served it, so the count is reported as unknown (`-1`) and that WARN
is not logged; verify the channel names and the data plane's reload metrics instead.

### YAML rule sets

`fluxgate.ratelimit.rule-sets` defines rule sets in `application.yml`, with path / method / header
matching, three algorithms, calendar quotas and access control, and no database:

```yaml
fluxgate:
  ratelimit:
    default-rule-set-id: api-limits
    rule-sets:
      - id: api-limits
        rules:
          - id: per-ip-100rpm
            scope: PER_IP
            matcher:
              path-patterns: [/api/**]
              methods: [GET, POST]
            bands:
              - capacity: 100
                window: 60s
```

Every rule set is built and validated at startup. See the
[YAML rule sets guide](docs/en/guides/yaml-rule-sets.md) for every key.

### MongoDB DDL Auto Mode

The `fluxgate.mongo.ddl-auto` property controls how FluxGate handles MongoDB collections:

| Mode | Description |
|------|-------------|
| `validate` | (Default) Validates that the collection exists **and** has a unique index on `{ruleSetId: 1, id: 1}` (any index name) that is not `sparse`, has no `partialFilterExpression` and no collation other than `simple`. Startup fails with the `createIndex` command otherwise. |
| `create` | Creates the collection if it doesn't exist and builds the indexes `ruleSetId_1_id_1_unique` (unique) and `id_1` through `MongoRateLimitRuleRepository#ensureIndexes()`. Duplicate `(ruleSetId, id)` pairs or a conflicting index **fail startup**, listing the pairs. |

Before upgrading an existing `validate` deployment, create the index yourself (details in the
[migration guide](docs/en/operations/migration-0.4.md#161-mongodb-unique-rule-index-and-rule-identity-breaking-28-29)):

```javascript
db.rate_limit_rules.createIndex({ ruleSetId: 1, id: 1 }, { unique: true, name: "ruleSetId_1_id_1_unique" })
```

**Example configuration:**

```yaml
fluxgate:
  mongo:
    enabled: true
    # docker/infra/mongo.yml credentials — change these in any real deployment
    uri: mongodb://fluxgate:fluxgate123@localhost:27017/fluxgate?authSource=admin
    database: fluxgate
    rule-collection: my_rate_limit_rules    # Custom collection name
    event-collection: my_rate_limit_events  # Optional: enable event logging
    ddl-auto: create                        # Auto-create collections and indexes
```

### Rate Limit Rule Configuration

```java
RateLimitRule rule = RateLimitRule.builder("api-rule")
    .name("API Rate Limit")
    .enabled(true)
    .scope(LimitScope.PER_IP)  // GLOBAL, PER_IP, PER_USER, PER_API_KEY, or CUSTOM
    .onLimitExceedPolicy(OnLimitExceedPolicy.REJECT_REQUEST)  // or WAIT_FOR_REFILL
    .addBand(RateLimitBand.builder(Duration.ofSeconds(1), 10)
        .label("10-per-second")
        .build())
    .addBand(RateLimitBand.builder(Duration.ofMinutes(1), 100)
        .label("100-per-minute")
        .build())
    .ruleSetId("api-limits")
    .attribute("tier", "standard")  // Custom attributes for tracking
    .build();
```

Band labels are optional. When you omit one, FluxGate derives `<capacity>-per-<windowSeconds>s`
(for example `100-per-60s`), or `<capacity>-per-<millis>ms` for a sub-second window
(`500-per-250ms`), and uses it as the bucket key segment, so two bands of the same rule can never
share a bucket. Two bands whose derived
labels collide are rejected by `build()` with an `InvalidRuleConfigException`. Renaming a
label moves that band's bucket, which resets it once.

### LimitScope Options

| LimitScope | Key Source | Resolved Key |
|------------|------------|--------------|
| `GLOBAL` | constant | `global` |
| `PER_IP` | `RequestContext.clientIp` | `ip:192.168.1.100` |
| `PER_USER` | `RequestContext.userId` | `user:user-123` |
| `PER_API_KEY` | `RequestContext.apiKey` | `key:abc123` |
| `CUSTOM` | `attributes.get(keyStrategyId)` | `custom:<value>` |

Key values are sanitised: a value of at most 256 `[A-Za-z0-9._:@-]` characters that
does not start with `h:` is kept as is; any other value becomes
`h:<restricted value>:<16 hex of its SHA-256>` (`a+1` becomes `h:a_1:<16 hex>`), or `h:<64 hex>`
when that form would exceed 256 characters (a value longer than 237 characters). The scope prefix
stays outside the hash (`user:h:<64 hex>`). Rewritten values are distinguished by a digest, subject
to hash collisions. Sanitisation cannot repair a collision introduced while composing the input.
When the value a scope needs is missing, `fluxgate.ratelimit.missing-key-behavior` decides between
falling back to the client IP (the key then carries `ip:`, its real source) and rejecting the request.

### Composite Key Example (IP + User)

`CUSTOM` reads one already-composed value from `RequestContext.attributes`; it does not validate
the individual components. The rule below only selects the application-supplied `ipUser` attribute.
It is not a general-purpose composite encoder.

```java
RateLimitRule rule = RateLimitRule.builder("composite-rule")
    .name("IP+User Rate Limit")
    .scope(LimitScope.CUSTOM)
    .keyStrategyId("ipUser")  // Looks up context.attributes.get("ipUser")
    .addBand(RateLimitBand.builder(Duration.ofMinutes(1), 10).build())
    .build();
```

Before supplying that attribute, observe these boundaries:

- **Trusted identity:** reuse the authenticated identity and client IP resolved by
  `RequestContextFactory` and the starter's `ClientIpExtractor`. Configure trusted proxies;
  do not re-read raw forwarded headers or bypass the extractor in the customizer. For tenants,
  verify membership at the application boundary rather than trusting `X-Tenant-Id`.
- **Unambiguous composition:** `tenantId + ":" + userId` is not collision-safe for arbitrary
  values: `("a:b", "c")` and `("a", "b:c")` both become `a:b:c`. Labels or a different delimiter
  alone are not a general fix. Define and test component boundaries, order, normalisation and
  length limits before use. IPv6 literals contain colons; do not silently strip them. This guide
  does not introduce a new encoder or change which characters the existing APIs accept.
- **Missing components:** if IP and user are required, do not set `ipUser` until both are present
  and validated, and configure `fluxgate.ratelimit.missing-key-behavior=REJECT`. A nonempty
  IP-only fallback attribute is still a valid `CUSTOM` value, so that setting will not reject
  it for a missing user. Do not encode missing values as `"null"` or an empty component.
  Authentication itself remains the application's responsibility.
- **Compatibility:** changing the composition or encoding creates different bucket identities
  and may grant fresh quota. Existing 0.3.x counters, allow/deny entries and mixed-version callers
  need an explicit transition plan; there is no general automatic counter migration.
- **Privacy:** sanitisation is not anonymisation. Custom attributes can be persisted by event
  recorders; do not compose reusable credentials or expose personal identifiers unintentionally.

### RequestContext Customization

Use a server-verified request attribute for tenant identity. An authentication filter must set
`verifiedTenantId` after checking the authenticated user's tenant membership, before FluxGate runs.
The customizer preserves the factory's authenticated identity and trusted client IP.

```java
@Bean
public RequestContextCustomizer requestContextCustomizer() {
    return (builder, request) -> {
        Object tenant = request.getAttribute("verifiedTenantId");
        if (tenant instanceof String && !((String) tenant).trim().isEmpty()) {
            builder.attribute("tenantId", (String) tenant);
        }
        return builder;
    };
}
```

> **Security note.** `PER_USER` and `PER_API_KEY` read `RequestContext.userId` / `apiKey`, and in
> `HEADERS` mode those come from the `X-User-Id` and `X-API-Key` request headers — which a client
> controls, so any caller can pick which bucket to spend. Since 0.4
> `fluxgate.ratelimit.identity.source` defaults to `PRINCIPAL`, which takes the authenticated
> principal and ignores the headers; `HEADERS` and `PRINCIPAL_THEN_HEADERS` are an explicit opt-in
> for deployments whose trusted proxy sets or strips them, and log a WARN at startup. A
> `RequestContextCustomizer` remains the escape hatch for anything more involved — see
> [docs/en/customization/request-context.md](docs/en/customization/request-context.md) and
> [SECURITY.md](SECURITY.md).

## Response Headers

FluxGate writes rate limit headers on allowed responses too, so a well behaved client can
pace itself instead of discovering the limit only after a 429. A value the limiter reports
as unknown (`-1`) is omitted rather than written as a misleading number.

| Header | Family | Meaning |
|--------|--------|---------|
| `X-RateLimit-Limit` | legacy | Capacity of the band that produced the decision |
| `X-RateLimit-Remaining` | legacy | Tokens left in that band |
| `X-RateLimit-Reset` | legacy | Epoch **seconds** at which that band resets: TOKEN_BUCKET full again, SLIDING_WINDOW everything counted has left the window, FIXED_WINDOW window end |
| `RateLimit-Limit` | IETF | Capacity of the band that produced the decision |
| `RateLimit-Remaining` | IETF | Tokens left in that band |
| `RateLimit-Reset` | IETF | **Delta seconds** until that band resets (same per-algorithm meaning) |
| `RateLimit-Policy` | IETF | Quota policy, for example `100;w=60`. Omitted when the window is unknown or sub-second |
| `Retry-After` | always | Rejections only, even with both families switched off. Whole seconds, rounded up, never `0` |

Switch the families independently with
`fluxgate.ratelimit.response.include-legacy-headers` and
`response.include-standard-headers`, or turn both off with
`fluxgate.ratelimit.include-headers=false`.

A rejected request receives an RFC 9457 problem document:

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json;charset=UTF-8
RateLimit-Limit: 100
RateLimit-Remaining: 0
RateLimit-Reset: 27
RateLimit-Policy: 100;w=60
Retry-After: 27

{"type":"about:blank","title":"Too Many Requests","status":429,
 "detail":"Rate limit exceeded, retry after 27 seconds","retryAfterMillis":26340}
```

Override the body with `fluxgate.ratelimit.response.body-template`, or take it over
completely with a `org.fluxgate.spring.filter.RateLimitResponseWriter` bean.

## Observability

FluxGate provides comprehensive observability features out of the box.

### Structured Logging

FluxGate populates the SLF4J MDC with correlation IDs, so the logs integrate
easily with aggregation systems like the ELK Stack or Splunk.

```json
{
  "timestamp": "2025-01-15T10:30:45.123Z",
  "level": "DEBUG",
  "logger": "org.fluxgate.spring.filter.FluxgateRateLimitFilter",
  "message": "Request completed",
  "traceId": "abc123-def456",
  "ruleSetId": "api-limits",
  "endpoint": "/api/test",
  "method": "GET",
  "clientIp": "192.168.1.100",
  "rateLimitAllowed": "true",
  "remainingTokens": "9",
  "statusCode": "200",
  "durationMs": "3"
}
```

The filter populates these SLF4J MDC keys (constants in
`org.fluxgate.core.constants.FluxgateConstants.MdcKeys`): `traceId`, `ruleSetId`, `method`,
`endpoint`, `clientIp`, `protocol`, `serverPort`, `userAgent`, `referer`, `userId`,
`apiKey` (masked), `rateLimitAllowed`, `remainingTokens`, `retryAfterMs`, `statusCode`,
`durationMs`, `error`, `errorMessage`, and `queryString` when
`fluxgate.ratelimit.log-query-string=true`. Without that setting `referer` is cut at the first `?`,
`#` or `;`, where a query string, a fragment or a `;jsessionid` begins.

FluxGate does **not** ship a logback configuration; turn the MDC into JSON with your own
encoder, for example [logstash-logback-encoder](https://github.com/logfellow/logstash-logback-encoder):

```xml
<appender name="JSON" class="ch.qos.logback.core.ConsoleAppender">
  <encoder class="net.logstash.logback.encoder.LogstashEncoder"/>
</appender>
```

Values derived from request headers are stripped of control characters and length-capped
before they reach the MDC, the API key is masked, and the MDC entries FluxGate found on
entry are restored when the request completes.

### Prometheus Metrics

FluxGate automatically exposes Micrometer-based metrics when `spring-boot-starter-actuator` is on the classpath.

The reviewed source uses Micrometer `1.16.7`. An application's Spring Boot BOM can override
transitive versions: keep Micrometer core, observation, commons and the registry on the same
patched family. With `spring-boot-starter-parent`, set `micrometer.version` in your application's
properties; with an imported BOM, explicitly manage the selected artifacts. On Boot 4 leave `micrometer.version`
alone: its BOM already manages 1.16.9 or later, and with 1.16.7 a Boot 4.2 application does not
start. Boot 3 and Boot 4 use `micrometer-registry-prometheus`; Boot 2 uses
`micrometer-registry-prometheus-simpleclient` to preserve its legacy Prometheus API. The [Java 11 sample](fluxgate-samples/fluxgate-sample-standalone-java11)
shows that compatibility setup. Verify `/actuator/prometheus` after changing the family.

Limiter failures are exposed through `fluxgate.limiter.failures` with `rule_set`, `endpoint`, `action`, and `exception` tags. Alert on non-zero `action=fail_open` in production, track `action=fail_closed` as a dependency incident signal, and `action=fallback_in_memory` as a "limits are per instance right now" signal.

**Available Metrics:**

| Metric | Type | Description |
|--------|------|-------------|
| `fluxgate_requests_total` | Counter | Rate limit decisions, tagged `result=allowed\|rejected`, plus `rule_set`, `endpoint`, `method` |
| `fluxgate_requests_duration_seconds` | Timer | Time spent deciding |
| `fluxgate_limiter_failures_total` | Counter | Limiter dependency failures by `action` and `exception` |
| `fluxgate_tokens_remaining` | Gauge | Remaining tokens in the bucket |
| `fluxgate_limiter_bucket_evictions_total` | Counter | In-memory buckets evicted by size or idle expiry. Each eviction resets that key's quota to full |

The meter is named `fluxgate.requests`; Prometheus appends `_total` to the counter. The
separate untagged `fluxgate.requests.total` meter that older versions also registered has
been removed, because both exported under the same Prometheus name. Sum over the `result`
tag instead.

**Example Prometheus output:**

```
# HELP fluxgate_requests_total FluxGate rate limit counter
# TYPE fluxgate_requests_total counter
fluxgate_requests_total{endpoint="/api/test",method="GET",result="allowed",rule_set="api-limits"} 42.0
fluxgate_requests_total{endpoint="/api/test",method="GET",result="rejected",rule_set="api-limits"} 3.0

# HELP fluxgate_tokens_remaining
# TYPE fluxgate_tokens_remaining gauge
fluxgate_tokens_remaining{endpoint="/api/test",rule_set="api-limits"} 8.0
```

`endpoint` values are normalized (`/api/users/42` → `/api/users/{id}`) and the number of
distinct values is capped by `fluxgate.metrics.max-endpoint-tags`, so a path-parameter
heavy API cannot grow the meter registry without bound.

**Configuration:**

```yaml
fluxgate:
  metrics:
    enabled: true  # default: true

management:
  endpoints:
    web:
      exposure:
        include: health,info,prometheus,metrics
  endpoint:
    prometheus:
      enabled: true
```

**Packaged dashboards and alerts:**

| Asset | Location |
|-------|----------|
| Grafana dashboard (10 panels) | [`docker/grafana/fluxgate-dashboard.json`](docker/grafana/fluxgate-dashboard.json) |
| Prometheus recording rules and alerts | [`docker/prometheus/fluxgate-alerts.yml`](docker/prometheus/fluxgate-alerts.yml) |

Import the dashboard JSON into Grafana and point the `datasource` variable at your
Prometheus; load the alert file with `rule_files` in `prometheus.yml`.

### Health

The `fluxgate` health indicator reports on the Redis and MongoDB dependencies, the
configured `failureBehavior` / `missingRuleBehavior`, and whether a filter and aspect bean
actually exist.

An unhealthy dependency reports the custom status **`DEGRADED`**, and FluxGate maps it to
**HTTP 503** by default, so a load balancer probing this endpoint takes the instance out of
rotation. Spring Boot's default status order does not know `DEGRADED` and would aggregate it to
`UP`, so FluxGate also contributes
`management.endpoint.health.status.order=down,out-of-service,degraded,up,unknown`: the root
`/actuator/health` and the readiness group (when it includes `fluxgate`) report `DEGRADED` and
answer 503 too. `fluxgate.actuator.health.degraded-http-status` changes the code (`0` leaves the
mapping to Spring Boot, which answers 200). FluxGate adds the order and the mapping as
lowest-precedence property defaults next to Spring Boot's own `DOWN` and `OUT_OF_SERVICE` = 503,
so any `management.endpoint.health.status.order` or `http-mapping` entry of yours still wins; an
order of yours that leaves out `degraded` is reported with a WARN at startup. A Redis Cluster that
reports `cluster_state` other than `ok`, failing slots, or an unreadable topology is `DOWN`.

When rate limiting itself is unavailable the filter answers **503** (with `Retry-After` only when
the wait is known), not 429: see `failure-behavior` and `missing-rule-behavior`.

Monitor `/actuator/health/fluxgate` for `DEGRADED` and `dependencyIssues=true`. Spring Boot hides
single components by default, and this address then answers 404: set
`management.endpoint.health.show-components: always`, and `show-details: when_authorized` for the
details.

## Building from Source

```bash
# Clone the repository
git clone https://github.com/OpenFluxGate/fluxgate.git
cd fluxgate

# Build all modules (needs JDK 21: the Boot 3 starter targets Java 17 and
# fluxgate-sample-standalone-java21 targets Java 21)
./mvnw clean install

# Build without tests
./mvnw clean install -DskipTests
```

### Test Tiers

FluxGate has two test tiers, so a clean checkout tests fully without infrastructure:

```bash
# Unit tests only - no Docker, no Redis, no MongoDB
./mvnw test

# Unit tests + integration tests (surefire + failsafe)
./mvnw verify

# Integration tests skipped explicitly
./mvnw verify -DskipITs

# Redis Cluster integration tests (opt-in profile)
./mvnw -pl fluxgate-redis-ratelimiter -am -Predis-cluster-it verify
```

Integration tests are the classes named `*IntegrationTest` or `*IT`. They obtain Redis and
MongoDB in this order:

1. a URI supplied through the environment,
2. a disposable [Testcontainers](https://testcontainers.com/) container,
3. **skip** — the tests abort with a JUnit assumption, they never fail, when neither is
   available.

| Variable | Purpose |
|----------|---------|
| `FLUXGATE_REDIS_URI` | Use an existing Redis instead of Testcontainers, e.g. `redis://localhost:6379` |
| `FLUXGATE_MONGO_URI` | Use an existing MongoDB, e.g. `mongodb://user:pass@localhost:27017/fluxgate?authSource=admin` |
| `FLUXGATE_MONGO_DB` | Database name to use with `FLUXGATE_MONGO_URI` |

Integration tests scope every key and collection they create to a per-JVM run id and clean
up only their own data, so pointing them at a shared development server is safe.

## Limitations

FluxGate is honest about what it does not do yet:

- **Cross-rule consumption is atomic only within one Redis slot.** On a standalone Redis,
  or when all keys of the matching rules hash to one cluster slot, every rule is evaluated
  all-or-nothing in a single Lua call. Otherwise rules are charged one by one and a later
  rejection refunds the earlier rules; between charge and refund concurrent requests see
  them a permit lower, and a refund that cannot run leaves the permit spent. Use one rule
  with several bands when you need strict atomicity on a cluster. The in-memory limiter is
  all-or-nothing across rules.
- **Rules load in the request thread.** When the rule cache has expired
  (`fluxgate.reload.cache.ttl`, five minutes by default) and MongoDB is down, the requests of a rule
  set wait for MongoDB one after another before `failure-behavior` applies. With the defaults of the
  driver that takes 30 seconds each, and it has no limit when MongoDB keeps the connection open but does
  not answer. Set timeouts in the URI, for example
  `mongodb://localhost:27017/fluxgate?serverSelectionTimeoutMS=2000&connectTimeoutMS=2000&socketTimeoutMS=2000`.
  MongoDB must also be reachable when the application starts; otherwise startup fails after the same
  30 seconds.
- **Requests wait when an established Redis connection breaks.** Until the circuit breaker opens,
  each request waits up to `fluxgate.redis.timeout-ms` (5 seconds by default) before
  `failure-behavior` or the fallback applies. The health endpoint waits as long on every probe, also
  after the breaker has opened. Lower the timeout if your threads or probes cannot wait that long.
- **A broken Redis connection can charge a request twice.** The Redis driver reconnects by itself
  and sends a command again that was still waiting. That happens only when the connection returns
  within `fluxgate.redis.timeout-ms`. A Redis failover can also lose the latest counts, because
  Redis replicates asynchronously.
- **The Java SDK is servlet based.** There is no WebFlux or reactive SDK or Spring Cloud
  Gateway filter. Applications in other languages can use the separate Envoy authorization service. `WAIT_FOR_REFILL` blocks a worker thread, which would need redesigning for a
  reactive stack.
- **No bucket introspection or manual reset API.** There is no endpoint to read or clear a
  single caller's bucket. The Java SDK's legacy rule-set reload resets the affected buckets.
  Published Envoy policies preserve the counter epoch by default; `resetCounters=true` explicitly
  starts a new epoch for the entire rule set.

## Documentation

- [FluxGate Core](fluxgate-core/README.md) - Core rate limiting concepts and API
- [Redis Rate Limiter](fluxgate-redis-ratelimiter/README.md) - Distributed rate limiting with Redis, Lua contract, key format
- [MongoDB Adapter](fluxgate-mongo-adapter/README.md) - Dynamic rule management
- [Spring Boot 4 Starter](fluxgate-spring-boot4-starter/README.md) - Setup for Spring Boot 4.0, 4.1 and 4.2
- [Spring Boot 3 Starter](fluxgate-spring-boot3-starter/README.md) - Auto-configuration and full property reference
- [Testkit](fluxgate-testkit/README.md) - In-memory handler, rule builders, JUnit 5 extension, header assertions, fault injection
- [Documentation Index](docs/README.md) - Architecture deep dives, customization guides, migration notes
- [@RateLimit Annotation Guide](docs/en/guides/annotation.md) - `@EnableFluxgateAspect`, all annotation attributes, `throwOnReject`, `@RestControllerAdvice` example, non-web usage, filter vs. aspect table
- [YAML Rule Sets Guide](docs/en/guides/yaml-rule-sets.md) - `fluxgate.ratelimit.rule-sets`: matcher, algorithms, calendar quotas, access control
- [Migrating to 0.4](docs/en/operations/migration-0.4.md) - Upgrade impact from 0.3.x
- [Changelog](CHANGELOG.md) - What changed, with the breaking list
- [Security Policy](SECURITY.md) - Reporting, secure defaults, tenant isolation
- [Contributing Guide](CONTRIBUTING.md) - How to contribute

## Contributing

We welcome contributions! Please see our [Contributing Guide](CONTRIBUTING.md) for details.

1. Fork the repository
2. Create a feature branch (`git checkout -b feature/amazing-feature`)
3. Commit your changes (`git commit -m 'Add amazing feature'`)
4. Push to the branch (`git push origin feature/amazing-feature`)
5. Open a Pull Request

## Related Projects

| Project | Description |
|---------|-------------|
| [FluxGate Studio](https://github.com/OpenFluxGate/fluxgate-studio) | Web-based admin UI for managing rate limit rules. From 0.7.0 on, use the Studio version with the same first two numbers |

## Roadmap

[ROADMAP.md](ROADMAP.md) lists what shipped in 0.4 and 0.5.0, what 0.7.0 contains (the Spring Boot 4
starter, the Boot 2 starter deprecation and the published testkit), and what follows: Java 17 and
the Boot 2 removal in 0.8.0, then a WebFlux filter and a Spring Cloud Gateway filter.

## License

This project is licensed under the MIT License - see the [LICENSE](LICENSE) file for details.

## Acknowledgments

- [Bucket4j](https://github.com/bucket4j/bucket4j) - The underlying rate limiting library
- [Lettuce](https://redis.github.io/lettuce/) - Redis client for Java
- [Spring Boot](https://spring.io/projects/spring-boot) - Application framework

---

**FluxGate** - Distributed Rate Limiting Made Simple

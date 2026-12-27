# FluxGate TestKit

Testing utilities for FluxGate.

## Overview

FluxGate TestKit provides:

- **`InMemoryRateLimitHandler`** - a real `FluxgateRateLimitHandler` with no Redis, no MongoDB and no Spring context, plus `reset()`
- **`FluxgateTestRules`** - fluent builders so "ten per minute per IP" fits on one line
- **`FluxgateInMemoryExtension`** - a JUnit 5 extension that resets buckets between tests and injects the handler as a test parameter
- **`RateLimitAssertions`** - AssertJ based assertions whose failure messages carry the whole decision
- **`RateLimitHeaderAssertions`** - framework-neutral assertions on the HTTP answer: status, `Retry-After`, `RateLimit-*` headers and the RFC 9457 problem body
- **`FaultyRateLimitHandler`** - a handler that times out, reports an open circuit breaker, fails every nth call or answers slowly, to test what your application does when the rate limit store is down
- JMH benchmarks live in the separate, unpublished `fluxgate-benchmarks` module (see [Benchmarks](#benchmarks))

The handler runs the same pipeline a Spring Boot application runs — `RateLimitEngine` over
`Bucket4jRateLimiter` — with rule sets held in a map. So a test written against it exercises real
key resolution, real multi-band evaluation and the real `RateLimitResponse` mapping, and it fails
when those change. What it deliberately does not do is distribute: buckets live in one instance, so
it cannot support a claim about cluster-wide limits. [In-memory and Redis](#in-memory-and-redis)
lists where the two differ.

## Dependencies

> **Published to Maven Central from 0.7.0.** Use `0.7.0` or later. The `0.1.0` and `0.1.1`
> artifacts that Maven Central also lists are empty JARs (a manifest and nothing else) whose POMs
> pull the MongoDB adapter and the Redis limiter into compile scope. Do not use them. Maven Central
> never deletes a release, so search results keep showing them.

Add the testkit to your test scope:

```xml
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-testkit</artifactId>
    <version>0.7.0</version>
    <scope>test</scope>
</dependency>
```

The only dependency it brings is `fluxgate-core` (with Bucket4j, Caffeine and SLF4J). It does not
depend on Spring, Redis, MongoDB or Testcontainers, so it works in Spring Boot 2, 3 and 4
applications and in plain Java tests alike. The 0.7.0 testkit is compiled for Java 11. From 0.8.0
it requires Java 17, together with the rest of the SDK.

The testkit is new on Maven Central and still 0.x: a minor release may change its API. Changes
follow the deprecation rules in [GOVERNANCE.md](../GOVERNANCE.md), and `PublicApiSnapshotTest`
fails the build on any signature change that was not made on purpose.

JUnit and AssertJ are `provided`-scope dependencies of the testkit, not transitive ones: your
project brings its own. The extension runs on JUnit 5 and on JUnit 6, which Spring Boot 4 manages;
CI tests it on both. If you use the testkit without them, `FluxgateInMemoryExtension` and
`RateLimitAssertions` will not resolve — add `junit-jupiter` and `assertj-core` (Spring Boot's
`spring-boot-starter-test` already contains both).

## Quick Start

```java
import static org.fluxgate.testkit.support.RateLimitAssertions.*;

import java.time.Duration;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.testkit.junit.FluxgateInMemoryExtension;
import org.fluxgate.testkit.support.FluxgateTestRules;
import org.fluxgate.testkit.support.InMemoryRateLimitHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

class RateLimitTest {

  @RegisterExtension
  static final FluxgateInMemoryExtension fluxgate =
      FluxgateInMemoryExtension.withRuleSet(
          FluxgateTestRules.rule("per-ip")
              .perIp()
              .band(Duration.ofMinutes(1), 2)
              .toRuleSet("api-limits"));

  @Test
  void allowsUpToCapacity(InMemoryRateLimitHandler handler) {
    RequestContext ctx = RequestContext.builder().clientIp("10.0.0.1").build();

    assertAllowed(handler.tryConsume(ctx, "api-limits"));
    assertAllowedWithRemaining(handler.tryConsume(ctx, "api-limits"), 0);
    assertRejectedWithRetryAfter(handler.tryConsume(ctx, "api-limits"), Duration.ofMinutes(1));
  }

  @Test
  void startsFreshInTheNextTest(InMemoryRateLimitHandler handler) {
    RequestContext ctx = RequestContext.builder().clientIp("10.0.0.1").build();
    assertAllowed(handler.tryConsume(ctx, "api-limits"));
  }
}
```

The second test passes because the extension resets every bucket before each test method. Without
that, rate limit suites pass in isolation and fail in order — the second method inherits the tokens
the first one spent.

## `FluxgateTestRules`

Builds rules through the production `RateLimitRule.Builder`, so the same validation applies: a rule
needs at least one band, and two bands of one rule may not share a derived key label.

| Method | Effect |
|--------|--------|
| `rule(id)` | Starts a rule: enabled, `PER_IP`, `REJECT_REQUEST` |
| `.perIp()` / `.perUser()` / `.perApiKey()` / `.global()` | Sets the `LimitScope` |
| `.perAttribute("tenantId")` | `CUSTOM` scope reading that `RequestContext` attribute |
| `.name(String)` | Rule name; defaults to the rule id |
| `.disabled()` | Marks the rule disabled, so the limiter skips it |
| `.waitForRefill()` | `OnLimitExceedPolicy.WAIT_FOR_REFILL` |
| `.band(window, capacity)` | Adds a band; key label is derived as `<capacity>-per-<windowSeconds>s` |
| `.band(window, capacity, label)` | Adds a band with an explicit label |
| `.band(RateLimitBand)` | Adds a band you built yourself: sliding, fixed or calendar windows |
| `.build()` | The `RateLimitRule` alone |
| `.toRuleSet(ruleSetId)` | A `RateLimitRuleSet` containing just this rule |

Several rules in one rule set:

```java
RateLimitRuleSet ruleSet =
    FluxgateTestRules.ruleSet(
        "api-limits",
        FluxgateTestRules.rule("burst").perIp().band(Duration.ofSeconds(1), 5),
        FluxgateTestRules.rule("sustained").perIp().band(Duration.ofMinutes(1), 100));
```

`RateLimitRuleSet.Builder` requires a `KeyResolver`, so `FluxgateTestRules` supplies one. The
default is `new LimitScopeKeyResolver()`, matching a Spring Boot application's default. Two
overloads change it:

```java
// missing-key-behavior=REJECT
FluxgateTestRules.ruleSet("api-limits", MissingKeyBehavior.REJECT, rule);

// your own resolver
FluxgateTestRules.ruleSet("api-limits", myKeyResolver, rule);
```

## `InMemoryRateLimitHandler`

```java
// one rule set
InMemoryRateLimitHandler handler = InMemoryRateLimitHandler.withRuleSet(ruleSet);

// several
InMemoryRateLimitHandler handler = InMemoryRateLimitHandler.withRuleSets(List.of(first, second));

// and when the missing-rule-set behaviour matters
InMemoryRateLimitHandler handler =
    InMemoryRateLimitHandler.builder()
        .ruleSet(ruleSet)
        .onMissingRuleSet(RateLimitEngine.OnMissingRuleSetStrategy.DENY)
        .build();
```

| Method | Purpose |
|--------|---------|
| `tryConsume(context, ruleSetId)` | One permit |
| `tryConsume(context, ruleSetId, permits)` | Weighted request |
| `reset()` | Discards every bucket |
| `reset(ruleSetId)` | Discards one rule set's buckets, leaving the others |
| `bucketCount()` | Live bucket count, one per rule and caller: a rule with two bands and three callers holds three |
| `getRuleSetIds()` | The rule sets served |
| `getRuleSetProvider()` | A `RateLimitRuleSetProvider` over the same rule sets, for wiring elsewhere |
| `getRateLimiter()` | The underlying `Bucket4jRateLimiter` |

The default `onMissingRuleSet` is `ALLOW`, because a test asking for an unknown rule set is usually
asserting that an unlimited path stays unlimited. Use `DENY` to mirror the fail-closed production
default, or `THROW` to make a typo in the rule set id fail loudly.

Instances are thread-safe, so a concurrency test can hammer one handler from several threads.

## `FluxgateInMemoryExtension`

Register it with `@RegisterExtension`, not `@ExtendWith`, because the rule sets are constructor
arguments.

| Factory | Use |
|---------|-----|
| `withRuleSet(ruleSet)` | One rule set |
| `withRuleSets(ruleSet...)` | Several |
| `withHandler(handler)` | A handler you built yourself |

A `static` field shares one handler — and one bucket cache — across the test class, which is what
you want: the reset before each test is what provides isolation. An instance field creates a handler
per test, which also works and costs a little more.

The extension injects any test, `@BeforeEach` or `@AfterEach` parameter of type
`InMemoryRateLimitHandler`. `getHandler()` reaches the same instance from anywhere else.

## `RateLimitAssertions`

`assertThat(response.isAllowed()).isTrue()` tells you a decision was wrong but not why. These
helpers fail with the whole decision in the message — remaining tokens, limit, retry delay, band.

| Assertion | Checks |
|-----------|--------|
| `assertAllowed(response)` | Allowed |
| `assertAllowedWithRemaining(response, n)` | Allowed and `remainingTokens == n` |
| `assertAllowedWithoutRule(response)` | Allowed with `remainingTokens == -1`, i.e. no rule was consulted |
| `assertRejected(response)` | Rejected |
| `assertRejectedWithRetryAfter(response, max)` | Rejected with `0 < retryAfterMillis <= max` |
| `assertRejectedWithRetryAfter(response, min, max)` | Rejected with the delay inside the range |
| `assertLimit(response, n)` | The advertised band capacity, which reaches the client as `RateLimit-Limit` |
| `assertBand(response, label)` | Which band produced the decision, by key label |
| `assertAllowed(result)` / `assertRejected(result)` | The same, on a core `RateLimitResult` |

The retry-delay assertions take a bound rather than an exact value, because the delay counts down
from the moment the bucket emptied — asserting equality makes the test fail whenever the machine is
slow.

## `RateLimitHeaderAssertions`

These check what the client sees, without tying the testkit to a web framework. Each assertion
takes the status code, the headers as a `Map` of lists or as a lookup function, and the body as a
string, so the same call works with `MockMvc`, `WebTestClient`, `RestTestClient`, a servlet mock
response or a real HTTP client. Header names match without regard to case.

| Assertion | Checks |
|-----------|--------|
| `assertRejected(status, headers)` | `429` with a positive whole number of seconds in `Retry-After` |
| `assertUnavailable(status, headers, delayKnown)` | `503`; `Retry-After` present when the delay is known, absent otherwise |
| `assertRetryAfterSeconds(headers, min, max)` | `Retry-After` within the inclusive range |
| `assertStandardHeaders(headers, limit, remaining)` | `RateLimit-Limit`, and `RateLimit-Remaining` unless `remaining` is negative |
| `assertProblemStatus(body, status)` | the `status` member of the RFC 9457 problem document |

```java
MockHttpServletResponse response = mockMvc.perform(get("/api/hello")).andReturn().getResponse();
RateLimitHeaderAssertions.assertRejected(response.getStatus(), response::getHeader);
RateLimitHeaderAssertions.assertProblemStatus(response.getContentAsString(), 429);
```

`fluxgate-samples/fluxgate-sample-filter` has a complete example, `RateLimitWithTestkitTest`, which
puts an `InMemoryRateLimitHandler` behind the real filter.

## `FaultyRateLimitHandler`

Register it as the application's `FluxgateRateLimitHandler` to see what a request gets when the rate
limit store fails. With the default `fluxgate.ratelimit.failure-behavior: DENY` the filter and the
aspect answer `503` without `Retry-After`, because FluxGate never invents a delay it does not know;
with `ALLOW` the request passes.

| Factory | Behaviour |
|---------|-----------|
| `timingOut()` | Every call throws `FluxgateTimeoutException` |
| `circuitOpen()` | Every call throws `CircuitBreakerOpenException` |
| `failing(supplier)` | Every call throws the exception you supply |
| `failEvery(n, delegate)` | Every nth call times out, the rest go to the delegate |
| `slow(delay, delegate)` | Every call waits, then goes to the delegate |

`callCount()` counts every call, failed ones included.

## In-memory and Redis

`InMemoryRedisParityIntegrationTest` in the unpublished `fluxgate-integration-tests` module runs the
same requests through the in-memory limiter and a real Redis and checks the first and the third row
below. The tests in `InMemoryRateLimitHandlerTest.RedisDifferenceTests` pin the in-memory side of the
others, so this table fails a build before it goes stale.

| Aspect | In-memory (testkit) | Redis |
|--------|---------------------|-------|
| `TOKEN_BUCKET` allow or reject, the retry delay, and `RateLimit-Remaining` on an allowed request | Same as Redis | Reference |
| Reported band and `RateLimit-Limit` on an allowed request | The smallest-capacity band of the rule with the fewest tokens left | The band with the fewest tokens left |
| Band, limit and remaining on a rejection that a longer band caused | The smallest-capacity band of the rule with the longest wait | The band that needs the longest wait |
| `SLIDING_WINDOW` | Gives back the whole capacity at the end of the window | Frees capacity sub-window by sub-window (`slidingWindowBuckets`) |
| `FIXED_WINDOW` | Counts the window from the first request; ignores the calendar and the zone | Starts at whole multiples of the window since 1970 UTC, with a `quotaPeriod` at the calendar boundary in the band's zone |
| Several application nodes | One JVM, one set of buckets | One bucket shared by every node |
| Clock | The JVM clock | Redis `TIME` |
| Bucket eviction | A bounded cache; an evicted bucket comes back full | Key TTL |

Use the testkit for application logic, status codes and headers, and for `TOKEN_BUCKET` counts.
Keep a Redis test for windows, calendar quotas and anything that depends on several nodes.

## Running the Testkit's Own Tests

The testkit's own tests need no infrastructure. The MongoDB and Redis end-to-end tests that used to
live here moved to the unpublished `fluxgate-integration-tests` module in 0.7.0, so they no longer
decide what the testkit hands to your classpath.

```bash
# Testkit tests - no Docker, no Redis, no MongoDB
./mvnw test -pl fluxgate-testkit -am

# The same on JUnit 6
./mvnw test -pl fluxgate-testkit -am -Djunit.jupiter.version=6.0.3

# One class
./mvnw test -pl fluxgate-testkit -Dtest=InMemoryRateLimitHandlerTest

# MongoDB and Redis end-to-end tests
./mvnw verify -pl fluxgate-integration-tests -am
```

After an intended change to the public API, regenerate the snapshot with
`./mvnw test -pl fluxgate-testkit -Dtest=PublicApiSnapshotTest -Dfluxgate.testkit.api.update=true`
and commit `src/test/resources/org/fluxgate/testkit/public-api.txt` with the change.

### How the integration tests find Redis and MongoDB

In this order:

1. a URI supplied through the environment,
2. a disposable [Testcontainers](https://testcontainers.com/) container,
3. **skip** — a JUnit assumption aborts the test. With `-Dfluxgate.it.require=true` (or
   `FLUXGATE_IT_REQUIRE=true`) the test fails instead; CI and the release workflow set it, so the
   end-to-end tests cannot pass by skipping.

| Variable | Purpose |
|----------|---------|
| `FLUXGATE_REDIS_URI` | Use an existing Redis, e.g. `redis://localhost:6379` |
| `FLUXGATE_MONGO_URI` | Use an existing MongoDB, e.g. `mongodb://user:pass@localhost:27017/fluxgate?authSource=admin` |
| `FLUXGATE_MONGO_DB` | Database name to use with `FLUXGATE_MONGO_URI` |

```bash
FLUXGATE_REDIS_URI=redis://localhost:6379 \
FLUXGATE_MONGO_URI='mongodb://fluxgate:secret@localhost:27017/fluxgate?authSource=admin' \
FLUXGATE_MONGO_DB=fluxgate \
  ./mvnw verify -pl fluxgate-integration-tests -am
```

Pointing the integration tier at a shared development server is safe. Every rule set id, bucket key
and collection carries a per-JVM run id, and cleanup deletes only what that run created:
`RedisContainerSupport.deleteKeys` refuses any pattern that does not start with `fluxgate:`, and no
test calls `flushdb()` or drops a collection it did not create.

Local infrastructure, if you want it:

```bash
docker compose -f ../docker/infra/redis-standalone.yml -f ../docker/infra/mongo.yml up -d
```

Those compose files are labelled local development only and bind every port to `127.0.0.1`.

## Writing New Tests

### Naming

Integration tests **must** be named `*IntegrationTest` or `*IT`, otherwise failsafe does not pick
them up and surefire runs them in the unit tier, where the infrastructure is absent.

Method names follow `should<ExpectedBehavior>When<Condition>`:

```java
@Test
void shouldRejectRequestWhenRateLimitExceeded() { }

@Test
void shouldRefillTokensAfterWindowExpires() { }
```

### Structure

```java
@Test
void shouldRejectRequestWhenRateLimitExceeded(InMemoryRateLimitHandler handler) {
    // Arrange
    RequestContext ctx = RequestContext.builder().clientIp("10.0.0.1").build();
    handler.tryConsume(ctx, "api-limits");
    handler.tryConsume(ctx, "api-limits");

    // Act
    RateLimitResponse response = handler.tryConsume(ctx, "api-limits");

    // Assert
    assertRejectedWithRetryAfter(response, Duration.ofMinutes(1));
}
```

### Testing against real Redis

When you need the distributed path rather than the in-memory one, use the support classes in
`fluxgate-integration-tests` as a template — `RedisContainerSupport` and `MongoContainerSupport`
implement the three-step resolution above. They are test sources and are not published. Keep two rules in mind:

- Scope every key to a run id (`RedisContainerSupport.newRunId()`), and delete only those keys.
- Bucket keys are `fluxgate:bucket:{<ruleSetId>:<ruleId>:<keyValue>}:<bandKeyLabel>`, and the hash
  fields are `tokens` and `last_refill_micros`. Assertions written against the 0.3.x layout
  (`fluxgate:{ruleSetId}:…`, `last_refill_nanos`) will not match.

## Benchmarks

The JMH microbenchmarks moved out of this module into `fluxgate-benchmarks`
(`org.fluxgate.benchmark`), which is never published, so JMH is no longer on the testkit's classpath.
They open real Redis and MongoDB connections and nothing there participates in semantic versioning.

```bash
./mvnw -pl fluxgate-benchmarks -am -Pbenchmark -DskipTests clean package
java -jar fluxgate-benchmarks/target/benchmarks.jar
java -jar fluxgate-benchmarks/target/benchmarks.jar RedisRateLimiterBenchmark -f 1 -wi 3 -i 5
```

| Benchmark | Measures |
|-----------|----------|
| `StandaloneRateLimiterBenchmark` | In-memory Bucket4j consumption |
| `RedisRateLimiterBenchmark` | Redis-backed consumption, including the Lua round trip |
| `MongoRuleLoadingBenchmark` | Rule set loading from MongoDB |
| `MongoEventRecordingBenchmark` | Event recording throughput |

Results depend entirely on the Redis and MongoDB instances they reach, so a number from a laptop
against a container is not comparable with one from a cluster. Publish the environment alongside any
number taken from here.

## Troubleshooting

### Integration tests are skipped

That is the designed behaviour of `fluxgate-integration-tests` when neither `FLUXGATE_*_URI` nor a
Docker daemon is available. Check `docker info`, or supply a URI. Pass `-Dfluxgate.it.require=true`
to make a missing target fail the build.

### `-pl fluxgate-testkit` fails to resolve a sibling module

Add `-am`, or run `./mvnw install -DskipTests` first. Without it Maven uses whatever version of
`fluxgate-core` is in `~/.m2`.

### Flaky rate limit tests

- Use a window long enough that nothing refills during the test (`Duration.ofHours(1)`) when you are
  asserting on exact counts.
- Reset between tests — `FluxgateInMemoryExtension` does it, a hand-rolled setup must call
  `handler.reset()`.
- Assert a retry-delay *range*, never an exact millisecond value.

### `FluxgateInMemoryExtension` cannot be resolved

Add `junit-jupiter` (and `assertj-core` for `RateLimitAssertions`) to your test scope. They are
`provided` here on purpose, so the testkit does not force a test framework on your project.

## Related Documentation

- [FluxGate Core](../fluxgate-core/README.md)
- [Redis Rate Limiter](../fluxgate-redis-ratelimiter/README.md) - Lua contract and key format
- [MongoDB Adapter](../fluxgate-mongo-adapter/README.md)
- [Contributing Guide](../CONTRIBUTING.md)

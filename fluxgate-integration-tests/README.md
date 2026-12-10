# FluxGate Integration Tests

End-to-end tests that run the MongoDB adapter, the Redis rate limiter and the testkit together.
This module is **not published**: it has no main sources, and its Testcontainers, MongoDB and Redis
test dependencies never reach an application. It took over the end-to-end tests that lived in
`fluxgate-testkit` before 0.6.0, so the published testkit depends only on `fluxgate-core`.

| Test | Checks |
|------|--------|
| `MongoRedisIsolationAndKeysIntegrationTest` | A rule stored in MongoDB is enforced in Redis: 100 allowed, the 101st rejected, callers isolated, key layout and TTL |
| `MongoRedisRateLimitIntegrationTest` | Twenty threads on one bucket allow exactly the capacity |
| `MongoRateLimitIntegrationTest` | Rules load from MongoDB and the window refills |
| `InMemoryRedisParityIntegrationTest` | The testkit's in-memory limiter and Redis agree on token bucket decisions and retry delays, and differ only where the testkit README says |
| `SharedRedisBucketIntegrationTest` | Three limiter instances with their own connections share one bucket and allow exactly the capacity |

```bash
./mvnw verify -pl fluxgate-integration-tests -am
./mvnw verify -pl fluxgate-integration-tests -am -Dfluxgate.it.require=true
```

The tests find Redis and MongoDB through `FLUXGATE_REDIS_URI`, `FLUXGATE_MONGO_URI` and
`FLUXGATE_MONGO_DB`, or start disposable Testcontainers. Without either they skip, unless
`-Dfluxgate.it.require=true` (or `FLUXGATE_IT_REQUIRE=true`) is set; CI and the release workflow set
it, so a missing service fails the build instead of skipping every test. See the
[testkit README](../fluxgate-testkit/README.md#how-the-integration-tests-find-redis-and-mongodb) for
the cleanup rules that make a shared development Redis safe to use.

package org.fluxgate.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.core.ratelimiter.RateLimiter;
import org.fluxgate.integration.support.RedisContainerSupport;
import org.fluxgate.redis.RedisRateLimiter;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.testkit.support.FluxgateTestRules;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Several limiter instances, each with its own Redis connection, share one bucket, as application
 * nodes behind a load balancer do. Together they must allow exactly the capacity.
 */
class SharedRedisBucketIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();

  private final List<RedisRateLimiterConfig> configs = new ArrayList<>();

  @AfterEach
  void tearDown() {
    if (!configs.isEmpty()) {
      RedisContainerSupport.deleteKeys(
          configs.get(0).getConnectionProvider(),
          RedisContainerSupport.KEY_PREFIX + "*" + RUN_ID + "*");
    }
    configs.forEach(RedisRateLimiterConfig::close);
  }

  @Test
  void instancesWithTheirOwnConnectionsShareOneBucket() throws Exception {
    int instances = 3;
    int threadsPerInstance = 8;
    int attemptsPerThread = 25;
    int capacity = 100;

    // A day long window refills one token every 864 s, so nothing comes back during the run.
    RateLimitRuleSet ruleSet =
        FluxgateTestRules.rule("shared")
            .perIp()
            .band(Duration.ofDays(1), capacity)
            .toRuleSet("shared-" + RUN_ID);
    RequestContext caller = RequestContext.builder().clientIp("203.0.113.50").build();

    String uri = RedisContainerSupport.redisUri();
    List<RateLimiter> limiters = new ArrayList<>();
    for (int i = 0; i < instances; i++) {
      RedisRateLimiterConfig config = newConfig(uri);
      configs.add(config);
      limiters.add(new RedisRateLimiter(config.getTokenBucketStore()));
    }

    AtomicInteger allowed = new AtomicInteger();
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(instances * threadsPerInstance);
    List<Future<?>> runs = new ArrayList<>();
    try {
      for (RateLimiter limiter : limiters) {
        for (int t = 0; t < threadsPerInstance; t++) {
          runs.add(
              pool.submit(
                  () -> {
                    start.await();
                    for (int a = 0; a < attemptsPerThread; a++) {
                      if (limiter.tryConsume(caller, ruleSet, 1).isAllowed()) {
                        allowed.incrementAndGet();
                      }
                    }
                    return null;
                  }));
        }
      }
      start.countDown();
      for (Future<?> run : runs) {
        run.get(60, TimeUnit.SECONDS);
      }
    } finally {
      pool.shutdownNow();
    }

    assertThat(instances * threadsPerInstance * attemptsPerThread).isGreaterThan(capacity);
    assertThat(allowed.get()).isEqualTo(capacity);
    for (RateLimiter limiter : limiters) {
      assertThat(limiter.tryConsume(caller, ruleSet, 1).isAllowed()).isFalse();
    }
  }

  private static RedisRateLimiterConfig newConfig(String uri) {
    try {
      return new RedisRateLimiterConfig(uri);
    } catch (IOException e) {
      throw new IllegalStateException("Could not connect to " + uri, e);
    }
  }
}

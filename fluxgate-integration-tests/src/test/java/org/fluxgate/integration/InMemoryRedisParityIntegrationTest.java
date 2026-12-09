package org.fluxgate.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.ratelimiter.RateLimitResult;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.core.ratelimiter.RateLimiter;
import org.fluxgate.integration.support.RedisContainerSupport;
import org.fluxgate.redis.RedisRateLimiter;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.testkit.support.FluxgateTestRules;
import org.fluxgate.testkit.support.InMemoryRateLimitHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs the same token bucket requests through the testkit in memory limiter and the Redis limiter.
 * Both allow and reject the same requests with the same retry delay, which is what lets an
 * application test with the testkit instead of a Redis container. When a longer band or a second
 * rule blocks a request, the two report a different band, limit and remaining count for that
 * rejection, which the testkit README documents. Sliding and fixed windows are only approximated in
 * memory and are not compared here.
 */
class InMemoryRedisParityIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();

  /** Clock skew between the JVM and Redis, and the time the requests themselves take. */
  private static final long RETRY_AFTER_TOLERANCE_NANOS = TimeUnit.SECONDS.toNanos(2);

  private RedisRateLimiterConfig redisConfig;
  private RateLimiter redis;

  @BeforeEach
  void setUp() throws IOException {
    redisConfig = new RedisRateLimiterConfig(RedisContainerSupport.redisUri());
    redis = new RedisRateLimiter(redisConfig.getTokenBucketStore());
  }

  @AfterEach
  void tearDown() {
    if (redisConfig != null) {
      RedisContainerSupport.deleteKeys(
          redisConfig.getConnectionProvider(),
          RedisContainerSupport.KEY_PREFIX + "*" + RUN_ID + "*");
      redisConfig.close();
    }
  }

  @Test
  void decisionsAndRetryDelaysMatchRequestForRequest() {
    RateLimitRuleSet ruleSet =
        FluxgateTestRules.ruleSet(
            "parity-" + RUN_ID,
            FluxgateTestRules.rule("per-ip")
                .perIp()
                .band(Duration.ofHours(1), 4)
                .band(Duration.ofDays(1), 6),
            FluxgateTestRules.rule("everyone").global().band(Duration.ofDays(1), 9));
    RateLimiter memory = InMemoryRateLimitHandler.withRuleSet(ruleSet).getRateLimiter();

    RequestContext first = RequestContext.builder().clientIp("203.0.113.41").build();
    RequestContext second = RequestContext.builder().clientIp("203.0.113.42").build();
    RequestContext[] callers = {
      first, first, first, second, first, second, second, first, second, second, first
    };
    long[] permits = {1, 2, 1, 1, 3, 1, 2, 1, 1, 4, 1};

    int allowed = 0;
    for (int step = 0; step < callers.length; step++) {
      RateLimitResult expected = redis.tryConsume(callers[step], ruleSet, permits[step]);
      RateLimitResult actual = memory.tryConsume(callers[step], ruleSet, permits[step]);
      String where = "request " + step + " asking for " + permits[step];

      assertThat(actual.isAllowed()).as(where).isEqualTo(expected.isAllowed());
      if (expected.isAllowed()) {
        allowed++;
        assertThat(actual.getRemainingTokens()).as(where).isEqualTo(expected.getRemainingTokens());
        assertThat(actual.getLimit()).as(where).isEqualTo(expected.getLimit());
        assertThat(actual.getBandLabel()).as(where).isEqualTo(expected.getBandLabel());
      } else {
        assertThat(actual.getNanosToWaitForRefill())
            .as(where)
            .isCloseTo(expected.getNanosToWaitForRefill(), within(RETRY_AFTER_TOLERANCE_NANOS));
      }
    }
    // Both outcomes must occur, or the comparison proves little.
    assertThat(allowed).isBetween(1, callers.length - 1);
  }

  @Test
  void aRejectionByTheLongerBandIsReportedAgainstTheSmallestBandInMemory() {
    RateLimitRuleSet ruleSet =
        FluxgateTestRules.rule("per-ip")
            .perIp()
            .band(Duration.ofHours(1), 4)
            .band(Duration.ofDays(1), 6)
            .toRuleSet("report-" + RUN_ID);
    RateLimiter memory = InMemoryRateLimitHandler.withRuleSet(ruleSet).getRateLimiter();
    RequestContext caller = RequestContext.builder().clientIp("203.0.113.43").build();

    assertThat(redis.tryConsume(caller, ruleSet, 4).isAllowed()).isTrue();
    assertThat(memory.tryConsume(caller, ruleSet, 4).isAllowed()).isTrue();

    // Three more permits need one more day token, four hours away, and three hour tokens.
    RateLimitResult expected = redis.tryConsume(caller, ruleSet, 3);
    RateLimitResult actual = memory.tryConsume(caller, ruleSet, 3);

    assertThat(expected.isAllowed()).isFalse();
    assertThat(actual.isAllowed()).isFalse();
    assertThat(actual.getNanosToWaitForRefill())
        .isCloseTo(expected.getNanosToWaitForRefill(), within(RETRY_AFTER_TOLERANCE_NANOS));
    assertThat(expected.getBandLabel()).isEqualTo("6-per-86400s");
    assertThat(expected.getLimit()).isEqualTo(6L);
    assertThat(expected.getRemainingTokens()).isEqualTo(2L);
    assertThat(actual.getBandLabel()).isEqualTo("4-per-3600s");
    assertThat(actual.getLimit()).isEqualTo(4L);
    assertThat(actual.getRemainingTokens()).isZero();
  }
}

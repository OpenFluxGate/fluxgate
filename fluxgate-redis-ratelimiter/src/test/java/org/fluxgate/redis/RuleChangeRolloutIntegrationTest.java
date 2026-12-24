package org.fluxgate.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.fluxgate.core.config.LimitScope;
import org.fluxgate.core.config.QuotaPeriod;
import org.fluxgate.core.config.RateLimitAlgorithm;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.config.RateLimitRule;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.exception.ScriptExecutionException;
import org.fluxgate.core.key.LimitScopeKeyResolver;
import org.fluxgate.core.ratelimiter.RateLimitResult;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.fluxgate.redis.support.RedisContainerSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A rule changes while its buckets are in use and the band keeps its label.
 *
 * <p>The label is part of the bucket key, so the buckets of the old configuration are still there
 * when the new one arrives. That happens on every rolling deployment, and whenever nodes learn
 * about a change at different times. A rule without a published revision has no reset procedure an
 * operator could follow, so it has to keep working, and to keep limiting.
 */
class RuleChangeRolloutIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();
  private static final Duration SECOND = Duration.ofSeconds(1);
  private static final Duration MINUTE = Duration.ofMinutes(1);
  private static final Duration DAY = Duration.ofDays(1);

  private static final RateLimitAlgorithm TOKEN_BUCKET = RateLimitAlgorithm.TOKEN_BUCKET;
  private static final RateLimitAlgorithm SLIDING_WINDOW = RateLimitAlgorithm.SLIDING_WINDOW;
  private static final RateLimitAlgorithm FIXED_WINDOW = RateLimitAlgorithm.FIXED_WINDOW;

  private static RedisRateLimiterConfig config;
  private static RedisRateLimiter limiter;

  @BeforeAll
  static void setUp() throws IOException {
    config = new RedisRateLimiterConfig(RedisContainerSupport.redisUri());
    limiter = new RedisRateLimiter(config.getTokenBucketStore());
  }

  @AfterAll
  static void tearDown() {
    if (config != null) {
      RedisContainerSupport.deleteKeys(config.getConnectionProvider(), "fluxgate:*" + RUN_ID + "*");
      config.close();
    }
  }

  @Test
  @DisplayName("token bucket: the usage counts on under a new window")
  void tokenBucketCountsItsUsageOnWhenTheWindowChanges() {
    spend("tb-window", band(DAY, 10, TOKEN_BUCKET), 8);

    RateLimitResult result = consume("tb-window", band(MINUTE, 10, TOKEN_BUCKET));

    assertThat(result.isAllowed()).isTrue();
    assertThat(result.getRemainingTokens()).isEqualTo(1);
  }

  @Test
  @DisplayName("token bucket: a raised limit is available at once, less what was used")
  void tokenBucketCountsItsUsageAgainstARaisedLimit() {
    spend("tb-raised", band(DAY, 10, TOKEN_BUCKET), 8);

    RateLimitResult result = consume("tb-raised", band(DAY, 20, TOKEN_BUCKET));

    assertThat(result.isAllowed()).isTrue();
    assertThat(result.getRemainingTokens()).isEqualTo(11);
  }

  @Test
  @DisplayName("token bucket: a lowered limit blocks a heavy caller for about one window")
  void aLoweredLimitDoesNotBlockForLongerThanAWindow() throws InterruptedException {
    // 1000 requests are the usage of 1000 seconds under the new limit.
    spend("tb-lowered", band(DAY, 1000, TOKEN_BUCKET), 1000);
    RateLimitBand lowered = band(SECOND, 1, TOKEN_BUCKET);
    RateLimitResult result = consume("tb-lowered", lowered);
    assertThat(result.isAllowed()).isFalse();

    long start = System.nanoTime();
    while (!result.isAllowed()) {
      assertThat(Duration.ofNanos(result.getNanosToWaitForRefill()))
          .as("what the caller is told")
          .isLessThanOrEqualTo(Duration.ofSeconds(2));
      assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
      Thread.sleep(50);
      result = consume("tb-lowered", lowered);
    }
  }

  @Test
  @DisplayName("sliding window: a new window starts empty")
  void slidingWindowStartsEmptyWhenTheWindowChanges() {
    spend("sw-window", band(DAY, 3, SLIDING_WINDOW), 3);

    RateLimitResult result = consume("sw-window", band(MINUTE, 3, SLIDING_WINDOW));

    assertThat(result.isAllowed()).isTrue();
    assertThat(result.getRemainingTokens()).isEqualTo(2);
  }

  @Test
  @DisplayName("fixed window: a shorter window does not wait for the end of the old one")
  void fixedWindowStartsEmptyWhenTheWindowChanges() {
    spend("fw-window", band(DAY.multipliedBy(1000), 3, FIXED_WINDOW), 3);

    RateLimitResult result = consume("fw-window", band(DAY, 3, FIXED_WINDOW));

    assertThat(result.isAllowed()).isTrue();
    assertThat(result.getRemainingTokens()).isEqualTo(2);
    assertThat(result.getResetTimeMillis())
        .isLessThanOrEqualTo(System.currentTimeMillis() + DAY.toMillis());
  }

  @Test
  @DisplayName("fixed window: the metadata of a long quota lasts as long as its count")
  void fixedWindowMetadataLastsAsLongAsTheCount() {
    // A caller may stay away for longer than the TTL cap of seven days before the rule changes.
    spend("fw-metadata", band(DAY.multipliedBy(100_000), 3, FIXED_WINDOW), 1);

    RedisConnectionProvider provider = config.getConnectionProvider();
    List<String> keys = provider.scanKeys("fluxgate:*{rollout-fw-metadata-" + RUN_ID + ":*", 1000L);
    assertThat(keys).hasSize(2);
    assertThat(keys)
        .extracting(provider::ttl)
        .allMatch(seconds -> seconds > DAY.multipliedBy(8).getSeconds());
  }

  @Test
  @DisplayName("a rollback finds the counter as it was")
  void aRollbackFindsTheCounterAsItWas() {
    RateLimitBand monthly =
        RateLimitBand.builder(Duration.ofDays(30), 3)
            .label("quota")
            .algorithm(FIXED_WINDOW)
            .quotaPeriod(QuotaPeriod.MONTHLY)
            .build();
    spend("rollback", monthly, 2);

    assertThat(consume("rollback", band(MINUTE, 3, FIXED_WINDOW)).getRemainingTokens())
        .isEqualTo(2);

    assertThat(consume("rollback", monthly).getRemainingTokens()).isZero();
    assertThat(consume("rollback", monthly).isAllowed()).isFalse();
  }

  static Stream<Arguments> configurationsWithTheirOwnCounter() {
    RateLimitBand sliding = band(DAY, 20, SLIDING_WINDOW);
    RateLimitBand longer = band(DAY.multipliedBy(2), 20, SLIDING_WINDOW);
    RateLimitBand finer =
        RateLimitBand.builder(DAY, 20)
            .label("quota")
            .algorithm(SLIDING_WINDOW)
            .slidingWindowBuckets(24)
            .build();
    RateLimitBand tokens = band(DAY, 20, TOKEN_BUCKET);
    return Stream.of(
        Arguments.of("sliding-window", List.of(sliding, longer)),
        Arguments.of("sub-buckets", List.of(sliding, finer)),
        Arguments.of("algorithm", List.of(sliding, tokens)),
        Arguments.of(
            "fixed-window",
            List.of(
                band(DAY.multipliedBy(1000), 20, FIXED_WINDOW),
                band(DAY.multipliedBy(2000), 20, FIXED_WINDOW))),
        Arguments.of("two-changes", List.of(sliding, longer, tokens)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("configurationsWithTheirOwnCounter")
  @DisplayName("nodes that disagree about a rule enforce one limit per configuration")
  void nodesThatDisagreeEnforceOneLimitPerConfiguration(String name, List<RateLimitBand> nodes) {
    assertThat(admitted("rollout-" + name, nodes, 200)).isEqualTo(20 * nodes.size());
  }

  static Stream<Arguments> tokenBucketConfigurations() {
    RateLimitBand before = band(DAY, 20, TOKEN_BUCKET);
    return Stream.of(
        Arguments.of("window", before, band(DAY.multipliedBy(2), 20, TOKEN_BUCKET)),
        Arguments.of("capacity", before, band(DAY, 10, TOKEN_BUCKET)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("tokenBucketConfigurations")
  @DisplayName("nodes that disagree about a token bucket share one limit")
  void nodesThatDisagreeAboutATokenBucketShareOneLimit(
      String name, RateLimitBand before, RateLimitBand after) {
    assertThat(admitted("shared-" + name, List.of(before, after), 200)).isEqualTo(20);
  }

  @Test
  @DisplayName("a published rule still refuses a new window without a new counter epoch")
  void aPublishedRuleRefusesANewWindowWithoutANewEpoch() {
    RateLimitBand before = band(DAY, 3, TOKEN_BUCKET);
    RateLimitBand after = band(MINUTE, 3, TOKEN_BUCKET);
    limiter.tryConsume(caller(), ruleSet("published", before, revision(1)), 1);

    assertThatThrownBy(
            () -> limiter.tryConsume(caller(), ruleSet("published", after, revision(2)), 1))
        .isInstanceOf(ScriptExecutionException.class)
        .hasMessageContaining("POLICY_RESET_REQUIRED");
  }

  private static Map<String, Object> revision(long revision) {
    return Map.of("fluxgate.counterRevision", revision);
  }

  private static void spend(String name, RateLimitBand band, long permits) {
    assertThat(limiter.tryConsume(caller(), ruleSet(name, band), permits).isAllowed()).isTrue();
  }

  private static RateLimitResult consume(String name, RateLimitBand band) {
    return limiter.tryConsume(caller(), ruleSet(name, band), 1);
  }

  /** Sends requests to the nodes in turn, each of which has its own idea of the band. */
  private static int admitted(String name, List<RateLimitBand> nodes, int requests) {
    int admitted = 0;
    for (int request = 0; request < requests; request++) {
      if (consume(name, nodes.get(request % nodes.size())).isAllowed()) {
        admitted++;
      }
    }
    return admitted;
  }

  private static RequestContext caller() {
    return RequestContext.builder().userId("user-1").build();
  }

  private static RateLimitBand band(Duration window, long capacity, RateLimitAlgorithm algorithm) {
    return RateLimitBand.builder(window, capacity).label("quota").algorithm(algorithm).build();
  }

  private static RateLimitRuleSet ruleSet(String name, RateLimitBand band) {
    return ruleSet(name, band, Map.of());
  }

  private static RateLimitRuleSet ruleSet(
      String name, RateLimitBand band, Map<String, Object> attributes) {
    return RateLimitRuleSet.builder("rollout-" + name + "-" + RUN_ID)
        .keyResolver(new LimitScopeKeyResolver())
        .rules(
            List.of(
                RateLimitRule.builder("rule")
                    .name("rule")
                    .scope(LimitScope.PER_USER)
                    .attributes(attributes)
                    .addBand(band)
                    .build()))
        .build();
  }
}

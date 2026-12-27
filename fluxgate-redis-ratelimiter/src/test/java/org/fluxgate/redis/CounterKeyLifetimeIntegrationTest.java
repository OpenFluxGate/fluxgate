package org.fluxgate.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.fluxgate.core.config.LimitScope;
import org.fluxgate.core.config.RateLimitAlgorithm;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.config.RateLimitRule;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.key.LimitScopeKeyResolver;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.fluxgate.redis.store.RedisTokenBucketStore;
import org.fluxgate.redis.support.RedisContainerSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * How long the keys of one caller stay in Redis.
 *
 * <p>A limiter keeps one set of keys per caller and rule. A key that outlives its window by days
 * makes the memory of the deployment grow with every caller seen in those days instead of with the
 * callers that are active, and anyone who can rotate the key value can grow it at will.
 */
class CounterKeyLifetimeIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();

  private static RedisRateLimiterConfig config;
  private static RedisConnectionProvider provider;
  private static RedisRateLimiter limiter;

  @BeforeAll
  static void setUp() throws IOException {
    config = new RedisRateLimiterConfig(RedisContainerSupport.redisUri());
    provider = config.getConnectionProvider();
    limiter = new RedisRateLimiter(config.getTokenBucketStore());
  }

  @AfterAll
  static void tearDown() {
    if (config != null) {
      RedisContainerSupport.deleteKeys(provider, "fluxgate:*" + RUN_ID + "*");
      config.close();
    }
  }

  @ParameterizedTest
  @EnumSource(RateLimitAlgorithm.class)
  @DisplayName("a rule without a published revision leaves no key behind after its window")
  void unpublishedRuleLeavesNoKeyBehindAfterItsWindow(RateLimitAlgorithm algorithm) {
    RateLimitRuleSet ruleSet = ruleSet("plain-" + algorithm, algorithm, 1, Map.of());

    limiter.tryConsume(caller(), ruleSet, 1); // admitted
    limiter.tryConsume(caller(), ruleSet, 1); // rejected

    List<String> keys = keysOf(ruleSet);
    assertThat(keys).isNotEmpty();
    // The script keeps a bucket a little longer than its window, which is a day here.
    long twoDays = Duration.ofDays(2).getSeconds();
    assertThat(keys)
        .allSatisfy(
            key -> assertThat(provider.ttl(key)).as("TTL of %s", key).isBetween(1L, twoDays));
  }

  @Test
  @DisplayName("a published rule keeps its revision fence for the maximum bucket TTL")
  void publishedRuleKeepsItsRevisionFence() {
    RateLimitRuleSet ruleSet =
        ruleSet(
            "published",
            RateLimitAlgorithm.TOKEN_BUCKET,
            1,
            Map.of("fluxgate.counterRevision", 3L));

    limiter.tryConsume(caller(), ruleSet, 1);

    // The fence keeps a node with an older policy out, so it has to outlive the bucket.
    long fenceTtl = RedisTokenBucketStore.DEFAULT_MAX_BUCKET_TTL.getSeconds();
    assertThat(keysOf(ruleSet))
        .filteredOn(key -> key.endsWith(":revision"))
        .singleElement()
        .satisfies(key -> assertThat(provider.ttl(key)).isBetween(fenceTtl - 5, fenceTtl));
  }

  @Test
  @DisplayName("a caller that comes back renews the metadata together with its bucket")
  void aConsumptionRenewsTheMetadataToo() {
    RateLimitRuleSet ruleSet = ruleSet("renewed", RateLimitAlgorithm.TOKEN_BUCKET, 2, Map.of());
    limiter.tryConsume(caller(), ruleSet, 1);

    // Without metadata a bucket passes for one of the current rule, so a change would go unnoticed.
    for (boolean admitted : new boolean[] {true, false}) {
      for (String key : keysOf(ruleSet)) {
        provider.eval(
            "return redis.call('EXPIRE', KEYS[1], 60)", new String[] {key}, new String[0]);
      }
      assertThat(limiter.tryConsume(caller(), ruleSet, 1).isAllowed()).isEqualTo(admitted);
      assertThat(keysOf(ruleSet))
          .hasSize(2)
          .allSatisfy(key -> assertThat(provider.ttl(key)).as("TTL of %s", key).isGreaterThan(60L));
    }
  }

  private static List<String> keysOf(RateLimitRuleSet ruleSet) {
    return provider.scanKeys("fluxgate:*{" + ruleSet.getId() + ":*", 1000L);
  }

  private static RequestContext caller() {
    return RequestContext.builder().userId("user-1").build();
  }

  private static RateLimitRuleSet ruleSet(
      String id, RateLimitAlgorithm algorithm, long capacity, Map<String, Object> attributes) {
    return RateLimitRuleSet.builder("lifetime-" + id + "-" + RUN_ID)
        .keyResolver(new LimitScopeKeyResolver())
        .rules(
            List.of(
                RateLimitRule.builder("rule")
                    .name("rule")
                    .scope(LimitScope.PER_USER)
                    .attributes(attributes)
                    .addBand(
                        RateLimitBand.builder(Duration.ofDays(1), capacity)
                            .algorithm(algorithm)
                            .build())
                    .build()))
        .build();
  }
}

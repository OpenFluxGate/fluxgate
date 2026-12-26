package org.fluxgate.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.fluxgate.core.config.LimitScope;
import org.fluxgate.core.config.RateLimitAlgorithm;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.config.RateLimitRule;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.key.LimitScopeKeyResolver;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.support.RedisContainerSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Several nodes, each with its own connection, spend the same quota at the same time.
 *
 * <p>The windows are so long that nothing is refilled and no window rolls over during the run, so
 * the expected number of admissions is exact.
 */
class ConcurrentAdmissionIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();
  private static final int NODES = 4;
  private static final int THREADS_PER_NODE = 4;
  private static final int ATTEMPTS_PER_THREAD = 25;
  private static final Duration DAY = Duration.ofDays(1);

  private static final List<RedisRateLimiterConfig> CONFIGS = new ArrayList<>();
  private static final List<RedisRateLimiter> LIMITERS = new ArrayList<>();

  @BeforeAll
  static void connect() throws IOException {
    for (int node = 0; node < NODES; node++) {
      RedisRateLimiterConfig config = new RedisRateLimiterConfig(RedisContainerSupport.redisUri());
      CONFIGS.add(config);
      LIMITERS.add(new RedisRateLimiter(config.getTokenBucketStore()));
    }
  }

  @AfterAll
  static void close() {
    if (!CONFIGS.isEmpty()) {
      RedisContainerSupport.deleteKeys(
          CONFIGS.get(0).getConnectionProvider(), "fluxgate:*" + RUN_ID + "*");
    }
    CONFIGS.forEach(RedisRateLimiterConfig::close);
  }

  @ParameterizedTest
  @EnumSource(RateLimitAlgorithm.class)
  @DisplayName("concurrent nodes admit exactly the capacity")
  void concurrentNodesAdmitExactlyTheCapacity(RateLimitAlgorithm algorithm) throws Exception {
    RateLimitRuleSet ruleSet =
        ruleSet("exact-" + algorithm, rule("only", LimitScope.PER_USER, band(algorithm, 100)));

    assertThat(admittedByAllNodes(ruleSet)).isEqualTo(100);
  }

  @Test
  @DisplayName("requests one rule rejects never spend the quota of another")
  void rejectionsNeverSpendTheQuotaOfAnotherRule() throws Exception {
    // The rules share neither key nor algorithm. On a single Redis they are evaluated in one call.
    RateLimitRule tight =
        rule("tight", LimitScope.PER_USER, band(RateLimitAlgorithm.TOKEN_BUCKET, 60));
    RateLimitRule wide =
        rule(
            "wide",
            LimitScope.PER_IP,
            band(RateLimitAlgorithm.FIXED_WINDOW, 90),
            band(RateLimitAlgorithm.SLIDING_WINDOW, 95));

    assertThat(admittedByAllNodes(ruleSet("shared", tight, wide))).isEqualTo(60);

    // 340 of the 400 attempts were rejected by the tight rule. The other bands were charged for
    // the 60 admitted ones only, so 30 requests are left, limited by the band of 90.
    RateLimitRuleSet wideOnly = ruleSet("shared", wide);
    assertThat(admittedByAllNodes(wideOnly)).isEqualTo(30);
  }

  private static int admittedByAllNodes(RateLimitRuleSet ruleSet) throws Exception {
    RequestContext caller =
        RequestContext.builder().userId("user-1").clientIp("203.0.113.7").build();
    int threads = NODES * THREADS_PER_NODE;
    CyclicBarrier start = new CyclicBarrier(threads);
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    try {
      List<Callable<Integer>> workers = new ArrayList<>();
      for (int i = 0; i < threads; i++) {
        RedisRateLimiter limiter = LIMITERS.get(i % NODES);
        workers.add(
            () -> {
              start.await(10, TimeUnit.SECONDS);
              int admitted = 0;
              for (int attempt = 0; attempt < ATTEMPTS_PER_THREAD; attempt++) {
                if (limiter.tryConsume(caller, ruleSet, 1).isAllowed()) {
                  admitted++;
                }
              }
              return admitted;
            });
      }
      int total = 0;
      for (Future<Integer> worker : pool.invokeAll(workers, 60, TimeUnit.SECONDS)) {
        total += worker.get();
      }
      return total;
    } finally {
      pool.shutdownNow();
    }
  }

  private static RateLimitBand band(RateLimitAlgorithm algorithm, long capacity) {
    // A day long fixed window would roll over in a run around midnight UTC.
    Duration window = algorithm == RateLimitAlgorithm.FIXED_WINDOW ? DAY.multipliedBy(1000) : DAY;
    return RateLimitBand.builder(window, capacity).algorithm(algorithm).build();
  }

  private static RateLimitRule rule(String id, LimitScope scope, RateLimitBand... bands) {
    RateLimitRule.Builder rule = RateLimitRule.builder(id).name(id).scope(scope);
    for (RateLimitBand band : bands) {
      rule.addBand(band);
    }
    return rule.build();
  }

  private static RateLimitRuleSet ruleSet(String id, RateLimitRule... rules) {
    return RateLimitRuleSet.builder("concurrent-" + id + "-" + RUN_ID)
        .keyResolver(new LimitScopeKeyResolver())
        .rules(List.of(rules))
        .build();
  }
}

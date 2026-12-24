package org.fluxgate.redis.script;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.fluxgate.core.config.RateLimitAlgorithm;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.fluxgate.redis.store.RedisTokenBucketStore;
import org.fluxgate.redis.support.InstrumentedScripts;
import org.fluxgate.redis.support.RedisContainerSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Pins how many Redis commands {@code token_bucket_consume.lua} issues per decision.
 *
 * <p>Redis executes one script at a time, so the commands inside the script are what limits the
 * throughput of a node. The number is the same on every machine, which makes it a check that can
 * fail a build; a benchmark on a shared runner is too noisy for that.
 *
 * <p>The budget is an upper bound. Lower it when the script gets cheaper. Raise it only on purpose,
 * together with a benchmark that shows what the extra commands cost.
 */
class ConsumeScriptCommandBudgetIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();
  private static final String COUNTER_KEY = "fluxgate:test-commands:" + RUN_ID;

  private static RedisRateLimiterConfig config;
  private static RedisConnectionProvider provider;
  private static RedisTokenBucketStore store;

  @BeforeAll
  static void setUp() throws IOException {
    config = new RedisRateLimiterConfig(RedisContainerSupport.redisUri());
    provider = config.getConnectionProvider();
    store = new RedisTokenBucketStore(InstrumentedScripts.countingCalls(provider, COUNTER_KEY));
  }

  @AfterAll
  static void tearDown() {
    if (config != null) {
      RedisContainerSupport.deleteKeys(provider, "fluxgate:*" + RUN_ID + "*");
      config.close();
    }
  }

  @ParameterizedTest(name = "{0}")
  @DisplayName("a decision stays within its command budget")
  @CsvSource({
    // commands per band for: the first request of a caller, an admitted one, a rejected one
    "TOKEN_BUCKET,   16, 17, 17",
    "SLIDING_WINDOW, 16, 17, 17",
    "FIXED_WINDOW,   14, 15, 14",
  })
  void decisionStaysWithinItsCommandBudget(
      RateLimitAlgorithm algorithm, long firstPerBand, long admittedPerBand, long rejectedPerBand) {
    for (int bandCount = 1; bandCount <= 3; bandCount++) {
      List<RateLimitBand> bands = new ArrayList<>();
      List<String> keys = new ArrayList<>();
      for (int i = 0; i < bandCount; i++) {
        bands.add(
            RateLimitBand.builder(Duration.ofHours(1 + i), 2)
                .label("band" + i)
                .algorithm(algorithm)
                .build());
        keys.add("fluxgate:bucket:{" + RUN_ID + ":" + algorithm + bandCount + "}:band" + i);
      }

      assertThat(store.tryConsume(keys, bands, 1).consumed()).isTrue();
      assertWithinBudget("first request", bandCount, firstPerBand);

      assertThat(store.tryConsume(keys, bands, 1).consumed()).isTrue();
      assertWithinBudget("admitted", bandCount, admittedPerBand);

      assertThat(store.tryConsume(keys, bands, 1).consumed()).isFalse();
      assertWithinBudget("rejected", bandCount, rejectedPerBand);
    }
  }

  private static void assertWithinBudget(String decision, int bandCount, long perBand) {
    // One TIME call per decision, whatever the number of bands.
    assertThat(InstrumentedScripts.commandCount(provider, COUNTER_KEY))
        .as("commands: %s, %s band(s)", decision, bandCount)
        .isBetween(1L, 1 + perBand * bandCount);
  }
}

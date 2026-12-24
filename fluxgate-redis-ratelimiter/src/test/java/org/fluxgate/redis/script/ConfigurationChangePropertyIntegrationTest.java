package org.fluxgate.redis.script;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.LongStream;
import org.fluxgate.core.config.RateLimitAlgorithm;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.fluxgate.redis.store.BucketState;
import org.fluxgate.redis.store.RedisTokenBucketStore;
import org.fluxgate.redis.support.InstrumentedScripts;
import org.fluxgate.redis.support.RedisContainerSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Changes the configuration of labelled bands at random while their buckets are in use, as nodes do
 * that have not all seen the latest version of a rule.
 *
 * <p>Two statements hold in whatever order the calls arrive. Configurations that cannot share a
 * counter decide as if each had a bucket of its own. A TOKEN_BUCKET carries its usage through every
 * change of capacity and window. A failure names the seed; run that seed alone to reproduce it.
 */
class ConfigurationChangePropertyIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();
  private static final String CLOCK_KEY = "fluxgate:test-clock:" + RUN_ID;
  private static final int SEEDS = 40;
  private static final int STEPS = 120;
  private static final long MICROS_PER_SECOND = 1_000_000L;

  /** Far ahead, because Redis drops a key as soon as its absolute expiry has passed. */
  private static final long CLOCK_START =
      Instant.parse("2100-01-01T00:00:00Z").getEpochSecond() * MICROS_PER_SECOND;

  /** The script rounds to a microsecond per call, which is far less than this part of a token. */
  private static final double ROUNDING = 0.001;

  private static RedisRateLimiterConfig config;
  private static RedisConnectionProvider provider;
  private static RedisTokenBucketStore store;

  @BeforeAll
  static void setUp() throws IOException {
    config = new RedisRateLimiterConfig(RedisContainerSupport.redisUri());
    provider = config.getConnectionProvider();
    store = new RedisTokenBucketStore(InstrumentedScripts.withVirtualClock(provider, CLOCK_KEY));
  }

  @AfterAll
  static void tearDown() {
    if (config != null) {
      RedisContainerSupport.deleteKeys(provider, "fluxgate:*" + RUN_ID + "*");
      config.close();
    }
  }

  static LongStream seeds() {
    return LongStream.range(0, SEEDS);
  }

  @ParameterizedTest(name = "seed {0}")
  @MethodSource("seeds")
  @DisplayName("configurations that share a bucket decide as if each had its own")
  void configurationsThatShareABucketDecideAsIfEachHadItsOwn(long seed) {
    Random random = new Random(seed);
    int bandCount = 1 + random.nextInt(3);
    List<List<RateLimitBand>> configurations = randomConfigurations(random, bandCount);
    List<String> shared = keys(seed + ":shared", bandCount);
    long now = CLOCK_START + random.nextInt(86_400) * MICROS_PER_SECOND;

    int admitted = 0;
    int rejected = 0;
    for (int step = 0; step < STEPS; step++) {
      now += randomGap(random);
      int configuration = random.nextInt(configurations.size());
      List<RateLimitBand> bands = configurations.get(configuration);
      List<String> own = keys(seed + ":own" + configuration, bandCount);
      String where = "seed " + seed + ", step " + step + ", bands " + bands;
      InstrumentedScripts.setClock(provider, CLOCK_KEY, now);

      List<Map<String, String>> before = snapshot(shared);
      assertThat(store.check(shared, bands, 1))
          .as("check at %s", where)
          .isEqualTo(store.check(own, bands, 1));
      assertThat(snapshot(shared)).as("a check writes nothing at %s", where).isEqualTo(before);

      BucketState state = store.tryConsume(shared, bands, 1);
      assertThat(state).as("decision at %s", where).isEqualTo(store.tryConsume(own, bands, 1));
      for (String key : shared) {
        assertThat(provider.ttl(key)).as("expiry of %s at %s", key, where).isNotEqualTo(-1L);
      }
      if (state.consumed()) {
        admitted++;
      } else {
        rejected++;
      }
    }

    // Guards the generator itself: traffic that is always admitted would prove nothing.
    assertThat(admitted).as("admitted with seed %s", seed).isPositive();
    assertThat(rejected).as("rejected with seed %s", seed).isPositive();
  }

  @ParameterizedTest(name = "seed {0}")
  @MethodSource("seeds")
  @DisplayName("a token bucket carries its usage through every change")
  void aTokenBucketCarriesItsUsageThroughEveryChange(long seed) {
    Random random = new Random(seed);
    List<RateLimitBand> configurations = new ArrayList<>();
    for (int i = 0; i < 3; i++) {
      Duration window = Duration.ofMillis(10_000L + random.nextInt(120_000));
      configurations.add(band(window, 1 + random.nextInt(12), RateLimitAlgorithm.TOKEN_BUCKET));
    }
    // Takes the bucket now and then, and must not disturb the usage of the others.
    RateLimitBand other = band(Duration.ofMinutes(1), 3, RateLimitAlgorithm.SLIDING_WINDOW);
    List<String> keys = keys(seed + ":usage", 1);
    long now = CLOCK_START;

    double usage = 0;
    double drainPerMicro = 0;
    long updatedAt = now;
    RateLimitBand last = null;
    long keptUntil = Long.MAX_VALUE;
    int admitted = 0;
    int rejected = 0;
    for (int step = 0; step < STEPS; step++) {
      now += randomGap(random);
      InstrumentedScripts.setClock(provider, CLOCK_KEY, now);
      if (random.nextInt(8) == 0) {
        store.tryConsume(keys, List.of(other), 1);
        if (last != null && keptUntil == Long.MAX_VALUE) {
          keptUntil = now + micros(last.getWindow());
        }
        continue;
      }
      RateLimitBand band = configurations.get(random.nextInt(configurations.size()));
      String where = "seed " + seed + ", step " + step + ", band " + band;

      BucketState check = store.check(keys, List.of(band), 1);
      BucketState state = store.tryConsume(keys, List.of(band), 1);

      usage = now >= keptUntil ? 0 : Math.max(0, usage - (now - updatedAt) * drainPerMicro);
      drainPerMicro = band.getCapacity() / (double) micros(band.getWindow());
      updatedAt = now;
      last = band;
      keptUntil = Long.MAX_VALUE;
      double free = band.getCapacity() - usage;
      if (Math.abs(free - 1) > ROUNDING) {
        assertThat(state.consumed()).as("%s tokens at %s", free, where).isEqualTo(free > 1);
      }
      assertThat(check.consumed()).as("check at %s", where).isEqualTo(state.consumed());
      assertThat(provider.ttl(keys.get(0))).as("expiry at %s", where).isPositive();
      if (state.consumed()) {
        usage++;
        admitted++;
      } else {
        rejected++;
      }
    }

    assertThat(admitted).as("admitted with seed %s", seed).isPositive();
    assertThat(rejected).as("rejected with seed %s", seed).isPositive();
  }

  @ParameterizedTest
  @EnumSource(RateLimitAlgorithm.class)
  @DisplayName("a counter that is set aside keeps the bucket alive")
  void aCounterThatIsSetAsideKeepsTheBucketAlive(RateLimitAlgorithm algorithm) {
    // Ends long after the TTL cap of seven days, like a monthly quota.
    RateLimitBand quota = band(Duration.ofDays(100_000), 3, RateLimitAlgorithm.FIXED_WINDOW);
    RateLimitBand changed = band(Duration.ofMinutes(2), 3, algorithm);
    RateLimitBand other = band(Duration.ofDays(1), 1, RateLimitAlgorithm.TOKEN_BUCKET);
    List<String> keys = keys("alive-" + algorithm, 2);
    RedisTokenBucketStore realClock = config.getTokenBucketStore();
    assertThat(realClock.tryConsume(keys, List.of(quota, other), 1).consumed()).isTrue();

    // The other band rejects, but the first one has changed hands.
    assertThat(realClock.tryConsume(keys, List.of(changed, other), 1).consumed()).isFalse();
    assertThat(provider.ttl(keys.get(0))).isGreaterThan(Duration.ofDays(8).getSeconds());

    assertThat(realClock.tryConsume(keys.subList(0, 1), List.of(changed), 1).consumed()).isTrue();
    assertThat(provider.ttl(keys.get(0))).isGreaterThan(Duration.ofDays(8).getSeconds());
    assertThat(realClock.check(keys.subList(0, 1), List.of(quota), 1).remainingTokens())
        .isEqualTo(2);
  }

  @Test
  @DisplayName("a check does not cut short the life of usage that another configuration counts")
  void aCheckDoesNotCutShortTheLifeOfUsage() {
    RateLimitBand before = band(Duration.ofDays(1), 10, RateLimitAlgorithm.TOKEN_BUCKET);
    RateLimitBand after = band(Duration.ofMinutes(1), 1, RateLimitAlgorithm.TOKEN_BUCKET);
    List<String> keys = keys("check", 1);
    RedisTokenBucketStore realClock = config.getTokenBucketStore();
    assertThat(realClock.tryConsume(keys, List.of(before), 10).consumed()).isTrue();

    assertThat(realClock.check(keys, List.of(after), 1).consumed()).isFalse();

    assertThat(provider.ttl(keys.get(0))).isGreaterThan(Duration.ofHours(1).getSeconds());
  }

  @Test
  @DisplayName("a counter without effect is dropped")
  void aCounterWithoutEffectIsDropped() {
    RateLimitBand before = band(Duration.ofSeconds(10), 3, RateLimitAlgorithm.SLIDING_WINDOW);
    RateLimitBand after = band(Duration.ofHours(1), 3, RateLimitAlgorithm.SLIDING_WINDOW);
    List<String> keys = keys("dropped", 1);

    InstrumentedScripts.setClock(provider, CLOCK_KEY, CLOCK_START);
    store.tryConsume(keys, List.of(before), 1);
    store.tryConsume(keys, List.of(after), 1);
    assertThat(provider.hgetall(keys.get(0))).containsKey("aside");

    InstrumentedScripts.setClock(provider, CLOCK_KEY, CLOCK_START + 10 * MICROS_PER_SECOND);
    assertThat(store.tryConsume(keys, List.of(after), 1).remainingTokens()).isEqualTo(1);
    assertThat(provider.hgetall(keys.get(0))).doesNotContainKey("aside");
  }

  /** Two to four configurations that differ in every band by more than the capacity. */
  private static List<List<RateLimitBand>> randomConfigurations(Random random, int bandCount) {
    int count = 2 + random.nextInt(3);
    // Token buckets share their usage by design, so at most one configuration uses them.
    int tokenBucket = random.nextInt(count);
    List<List<RateLimitBand>> configurations = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      List<RateLimitBand> bands = new ArrayList<>();
      for (int j = 0; j < bandCount; j++) {
        Duration window = Duration.ofMillis(10_000L * (i + 1) + random.nextInt(9_000));
        RateLimitAlgorithm algorithm =
            i == tokenBucket
                ? RateLimitAlgorithm.TOKEN_BUCKET
                : random.nextBoolean()
                    ? RateLimitAlgorithm.SLIDING_WINDOW
                    : RateLimitAlgorithm.FIXED_WINDOW;
        bands.add(band(window, 1 + random.nextInt(6), algorithm));
      }
      configurations.add(bands);
    }
    return configurations;
  }

  private static long randomGap(Random random) {
    return random.nextInt(20) == 0
        ? random.nextInt(60_000_000)
        : random.nextInt(4) == 0 ? 0 : random.nextInt(3_000_000);
  }

  private static long micros(Duration duration) {
    return duration.toNanos() / 1_000L;
  }

  private static RateLimitBand band(Duration window, long capacity, RateLimitAlgorithm algorithm) {
    return RateLimitBand.builder(window, capacity).label("quota").algorithm(algorithm).build();
  }

  private static List<String> keys(String name, int count) {
    List<String> keys = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      keys.add("fluxgate:bucket:{" + RUN_ID + ":" + name + "}:band" + i);
    }
    return keys;
  }

  private static List<Map<String, String>> snapshot(List<String> keys) {
    List<Map<String, String>> state = new ArrayList<>();
    for (String key : keys) {
      state.add(provider.hgetall(key));
      state.add(provider.hgetall(RedisTokenBucketStore.metadataKey(key)));
    }
    return state;
  }
}

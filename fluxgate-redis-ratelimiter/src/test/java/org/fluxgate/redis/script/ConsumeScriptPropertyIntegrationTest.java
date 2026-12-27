package org.fluxgate.redis.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Drives {@code token_bucket_consume.lua} with random traffic on a virtual clock and compares every
 * decision with an independent model written in exact integer arithmetic.
 *
 * <p>The example based tests pin single situations; this one covers what lies between them: random
 * combinations of one to three bands of any algorithm, random gaps between requests, and permits
 * above one. It holds for every step that
 *
 * <ul>
 *   <li>the script admits a request exactly when every band of the model can serve it,
 *   <li>a rejected request changes no band,
 *   <li>check-only mode gives the same answer as the consumption that follows it, and
 *   <li>a client that waits for the reported time is admitted, and was not told to wait longer than
 *       it had to.
 * </ul>
 *
 * <p>Nothing sleeps. A failure names the seed; run that seed alone to reproduce it.
 */
class ConsumeScriptPropertyIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();
  private static final String CLOCK_KEY = "fluxgate:test-clock:" + RUN_ID;
  private static final int SEEDS = 60;
  private static final int STEPS = 120;
  private static final long MICROS_PER_SECOND = 1_000_000L;

  /**
   * Where the virtual clock starts. Fixed, so that a seed always meets the same window boundaries,
   * and far ahead, because Redis drops a key as soon as its absolute expiry has passed.
   */
  private static final long CLOCK_START =
      Instant.parse("2100-01-01T00:00:00Z").getEpochSecond() * MICROS_PER_SECOND;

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
  @DisplayName("every decision matches the model")
  void everyDecisionMatchesTheModel(long seed) {
    Random random = new Random(seed);
    long now = CLOCK_START + random.nextInt(86_400) * MICROS_PER_SECOND;

    List<RateLimitBand> bands = new ArrayList<>();
    List<String> keys = new ArrayList<>();
    List<Model> models = new ArrayList<>();
    int bandCount = 1 + random.nextInt(3);
    for (int i = 0; i < bandCount; i++) {
      RateLimitBand band = randomBand(random, i);
      bands.add(band);
      keys.add("fluxgate:bucket:{" + RUN_ID + ":" + seed + "}:band" + i);
      models.add(Model.of(band));
    }
    long smallestCapacity = bands.stream().mapToLong(RateLimitBand::getCapacity).min().orElse(1);
    long shortestWindow =
        bands.stream().mapToLong(band -> micros(band.getWindow())).min().orElse(MICROS_PER_SECOND);

    int admitted = 0;
    int rejected = 0;
    for (int step = 0; step < STEPS; step++) {
      now += randomGap(random, shortestWindow, smallestCapacity);
      long permits = 1 + random.nextInt((int) Math.min(3, smallestCapacity));
      String where = "seed " + seed + ", step " + step + ", bands " + bands;
      InstrumentedScripts.setClock(provider, CLOCK_KEY, now);

      Boolean expected = expectedDecision(models, now, permits);
      BucketState check = store.check(keys, bands, permits);
      Map<String, Map<String, String>> before = snapshot(keys);
      BucketState state = store.tryConsume(keys, bands, permits);

      if (expected != null) {
        assertThat(state.consumed()).as("decision at %s", where).isEqualTo(expected);
      }
      assertThat(check.consumed()).as("check-only at %s", where).isEqualTo(state.consumed());
      assertThat(check.bandIndex()).as("check-only band at %s", where).isEqualTo(state.bandIndex());

      if (state.consumed()) {
        admitted++;
        for (Model model : models) {
          model.consume(now, permits);
        }
      } else {
        rejected++;
        assertThat(snapshot(keys)).as("a rejection is free at %s", where).isEqualTo(before);
        long waitMicros = state.nanosToWaitForRefill() / 1_000L;
        assertThat(waitMicros)
            .as("wait at %s", where)
            .isPositive()
            .isCloseTo(expectedWait(models, now, permits), within(step + 2L));
        InstrumentedScripts.setClock(provider, CLOCK_KEY, now + waitMicros);
        assertThat(store.check(keys, bands, permits).consumed())
            .as("a client that waited as told is admitted at %s", where)
            .isTrue();
      }
    }

    // Guards the generator itself: traffic that is always admitted would prove nothing.
    assertThat(admitted).as("admitted with seed %s", seed).isPositive();
    assertThat(rejected).as("rejected with seed %s", seed).isPositive();
  }

  @Test
  @DisplayName("the wait counts the part of a token that is already earned")
  void theWaitCountsThePartOfATokenThatIsAlreadyEarned() {
    long start = CLOCK_START;
    List<RateLimitBand> bands =
        List.of(RateLimitBand.builder(Duration.ofMinutes(1), 1).label("example").build());
    List<String> keys = List.of("fluxgate:bucket:{" + RUN_ID + ":example}:example");

    InstrumentedScripts.setClock(provider, CLOCK_KEY, start);
    assertThat(store.tryConsume(keys, bands, 1).consumed()).isTrue();

    // One token per minute, and 55 seconds have passed: the next one is due in five.
    InstrumentedScripts.setClock(provider, CLOCK_KEY, start + 55 * MICROS_PER_SECOND);
    BucketState rejected = store.tryConsume(keys, bands, 1);

    assertThat(rejected.consumed()).isFalse();
    assertThat(Duration.ofNanos(rejected.nanosToWaitForRefill())).isEqualTo(Duration.ofSeconds(5));
  }

  @Test
  @DisplayName("the reset time counts the part of a token that is already earned")
  void theResetTimeCountsThePartOfATokenThatIsAlreadyEarned() {
    List<RateLimitBand> bands =
        List.of(RateLimitBand.builder(Duration.ofMinutes(1), 2).label("example").build());
    List<String> keys = List.of("fluxgate:bucket:{" + RUN_ID + ":reset}:example");
    InstrumentedScripts.setClock(provider, CLOCK_KEY, CLOCK_START);
    assertThat(store.tryConsume(keys, bands, 2).consumed()).isTrue();

    // One token per 30 seconds, and 20 seconds have passed. The bucket is full again in 40.
    InstrumentedScripts.setClock(provider, CLOCK_KEY, CLOCK_START + 20 * MICROS_PER_SECOND);
    BucketState rejected = store.tryConsume(keys, bands, 1);
    assertThat(rejected.consumed()).isFalse();
    assertThat(rejected.resetTimeMillis())
        .isEqualTo((CLOCK_START + 60 * MICROS_PER_SECOND) / 1_000L);

    // The token of second 30 is taken at second 50, so the next one is due at second 60.
    InstrumentedScripts.setClock(provider, CLOCK_KEY, CLOCK_START + 50 * MICROS_PER_SECOND);
    BucketState admitted = store.tryConsume(keys, bands, 1);
    assertThat(admitted.consumed()).isTrue();
    assertThat(admitted.resetTimeMillis())
        .isEqualTo((CLOCK_START + 90 * MICROS_PER_SECOND) / 1_000L);
  }

  @Test
  @DisplayName("a clock that steps back neither gives nor takes tokens")
  void aClockThatStepsBackNeitherGivesNorTakesTokens() {
    // Happens when Redis fails over to a replica whose clock is behind.
    long start = CLOCK_START;
    List<RateLimitBand> bands =
        List.of(RateLimitBand.builder(Duration.ofMinutes(1), 6).label("example").build());
    List<String> keys = List.of("fluxgate:bucket:{" + RUN_ID + ":step-back}:example");

    InstrumentedScripts.setClock(provider, CLOCK_KEY, start);
    assertThat(store.tryConsume(keys, bands, 4).remainingTokens()).isEqualTo(2);

    InstrumentedScripts.setClock(provider, CLOCK_KEY, start - 30 * MICROS_PER_SECOND);
    assertThat(store.check(keys, bands, 1).remainingTokens()).isEqualTo(2);
    assertThat(store.tryConsume(keys, bands, 1).remainingTokens()).isEqualTo(1);

    InstrumentedScripts.setClock(provider, CLOCK_KEY, start);
    assertThat(store.check(keys, bands, 1).remainingTokens()).isEqualTo(1);
  }

  private static RateLimitBand randomBand(Random random, int index) {
    RateLimitAlgorithm[] algorithms = RateLimitAlgorithm.values();
    RateLimitAlgorithm algorithm = algorithms[random.nextInt(algorithms.length)];
    long capacity = 1 + random.nextInt(12);
    Duration window = Duration.ofMillis(10_000L + random.nextInt(3_600_000));
    RateLimitBand.Builder builder =
        RateLimitBand.builder(window, capacity).label("band" + index).algorithm(algorithm);
    if (algorithm == RateLimitAlgorithm.SLIDING_WINDOW) {
      builder.slidingWindowBuckets(2 + random.nextInt(9));
    }
    return builder.build();
  }

  /** Mostly bursts and gaps around one token's refill time, now and then a jump over a window. */
  private static long randomGap(Random random, long window, long capacity) {
    switch (random.nextInt(10)) {
      case 0:
        return 0;
      case 1:
        return (long) (window * (1 + random.nextDouble() * 2));
      case 2:
      case 3:
        return (long) (window * random.nextDouble() / 2);
      default:
        return 1 + (long) (window / (double) capacity * random.nextDouble());
    }
  }

  /** Returns null when a token bucket is within rounding distance of the decision. */
  private static Boolean expectedDecision(List<Model> models, long now, long permits) {
    boolean admitted = true;
    boolean uncertain = false;
    for (Model model : models) {
      Boolean decision = model.canServe(now, permits);
      if (decision == null) {
        uncertain = true;
      } else {
        admitted &= decision;
      }
    }
    return admitted && uncertain ? null : Boolean.valueOf(admitted);
  }

  /** The time until every band can serve the permits, if nothing else is consumed meanwhile. */
  private static long expectedWait(List<Model> models, long now, long permits) {
    return models.stream().mapToLong(model -> model.servesAt(now, permits)).max().orElse(now) - now;
  }

  private static Map<String, Map<String, String>> snapshot(List<String> keys) {
    Map<String, Map<String, String>> state = new LinkedHashMap<>();
    for (String key : keys) {
      state.put(key, provider.hgetall(key));
    }
    return state;
  }

  private static long micros(Duration duration) {
    return duration.toNanos() / 1_000L;
  }

  /** One band of the reference model. It shares no code with the script. */
  private abstract static class Model {
    final long capacity;
    final long window;

    Model(RateLimitBand band) {
      this.capacity = band.getCapacity();
      this.window = micros(band.getWindow());
    }

    /** Whether the band can serve the permits, or null when it is a matter of rounding. */
    abstract Boolean canServe(long now, long permits);

    /** The first moment from {@code now} on at which the band can serve the permits. */
    abstract long servesAt(long now, long permits);

    abstract void consume(long now, long permits);

    static Model of(RateLimitBand band) {
      switch (band.getAlgorithm()) {
        case TOKEN_BUCKET:
          return new TokenBucket(band);
        case SLIDING_WINDOW:
          return new SlidingWindow(band);
        default:
          return new FixedWindow(band);
      }
    }
  }

  /** Counts in units of token x micros, so that a partial token is an exact integer. */
  private static final class TokenBucket extends Model {
    private long credit;
    private long updatedAt = -1;
    private long refills;

    TokenBucket(RateLimitBand band) {
      super(band);
      credit = capacity * window;
    }

    private void refillUntil(long now) {
      if (updatedAt >= 0) {
        long elapsed = Math.min(now - updatedAt, window);
        credit = Math.min(capacity * window, credit + elapsed * capacity);
      }
      updatedAt = now;
      refills++;
    }

    @Override
    Boolean canServe(long now, long permits) {
      refillUntil(now);
      long difference = credit - permits * window;
      // The script rounds the refill time down to a microsecond once per refill.
      if (difference != 0 && Math.abs(difference) <= refills * capacity) {
        return null;
      }
      return difference >= 0;
    }

    @Override
    long servesAt(long now, long permits) {
      long missing = Math.max(0, permits * window - credit);
      return now + (missing + capacity - 1) / capacity;
    }

    @Override
    void consume(long now, long permits) {
      credit = Math.max(0, credit - permits * window);
    }
  }

  private static final class SlidingWindow extends Model {
    private final long buckets;
    private final long subBucket;
    private final List<long[]> requests = new ArrayList<>();

    SlidingWindow(RateLimitBand band) {
      super(band);
      buckets = band.getSlidingWindowBuckets();
      subBucket = window / buckets;
    }

    @Override
    long servesAt(long now, long permits) {
      long moment = now;
      while (!canServe(moment, permits)) {
        moment = (moment / subBucket + 1) * subBucket;
      }
      return moment;
    }

    @Override
    Boolean canServe(long now, long permits) {
      long oldestCounted = now / subBucket - buckets + 1;
      long counted = 0;
      for (long[] request : requests) {
        if (request[0] / subBucket >= oldestCounted) {
          counted += request[1];
        }
      }
      return counted + permits <= capacity;
    }

    @Override
    void consume(long now, long permits) {
      requests.add(new long[] {now, permits});
    }
  }

  private static final class FixedWindow extends Model {
    private final List<long[]> requests = new ArrayList<>();

    FixedWindow(RateLimitBand band) {
      super(band);
    }

    @Override
    long servesAt(long now, long permits) {
      return canServe(now, permits) ? now : now - now % window + window;
    }

    @Override
    Boolean canServe(long now, long permits) {
      long windowStart = now - now % window;
      long counted = 0;
      for (long[] request : requests) {
        if (request[0] >= windowStart) {
          counted += request[1];
        }
      }
      return counted + permits <= capacity;
    }

    @Override
    void consume(long now, long permits) {
      requests.add(new long[] {now, permits});
    }
  }
}

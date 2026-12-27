package org.fluxgate.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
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
import org.fluxgate.redis.store.RedisTokenBucketStore;
import org.fluxgate.redis.support.InstrumentedScripts;
import org.fluxgate.redis.support.RedisContainerSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A calendar quota at the moment its period ends.
 *
 * <p>The end of the period is computed by the application and compared with the clock of Redis. The
 * two never agree exactly: an application clock that is a little behind, or a request that is on
 * its way when the day ends, presents an end that has already passed. That is normal at every
 * midnight and must not turn into an error.
 */
class CalendarQuotaBoundaryIntegrationTest {

  private static final String RUN_ID = RedisContainerSupport.newRunId();
  private static final String CLOCK_KEY = "fluxgate:test-clock:" + RUN_ID;
  private static final ZoneId ZONE = ZoneOffset.UTC;

  private static RedisRateLimiterConfig config;
  private static RedisConnectionProvider provider;
  private static RedisTokenBucketStore store;
  private static RedisRateLimiter limiter;

  @BeforeAll
  static void setUp() throws IOException {
    config = new RedisRateLimiterConfig(RedisContainerSupport.redisUri());
    provider = config.getConnectionProvider();
    store = new RedisTokenBucketStore(InstrumentedScripts.withVirtualClock(provider, CLOCK_KEY));
    limiter = new RedisRateLimiter(store);
  }

  @AfterAll
  static void tearDown() {
    if (config != null) {
      RedisContainerSupport.deleteKeys(provider, "fluxgate:*" + RUN_ID + "*");
      config.close();
    }
  }

  @ParameterizedTest
  @EnumSource(QuotaPeriod.class)
  @DisplayName("a request that crosses the end of the period is charged to the next one")
  void aRequestThatCrossesTheEndOfThePeriodIsChargedToTheNextOne(QuotaPeriod period) {
    RateLimitRuleSet ruleSet = ruleSet("single-" + period, band(period, ZONE));
    long end = nextStart(LocalDate.now(ZONE), period, ZONE);
    LocalDate firstDay = Instant.ofEpochMilli(end).atZone(ZONE).toLocalDate();
    long following = nextStart(firstDay, period, ZONE);

    // The last moment of the current period: the quota of three is used up.
    redisTimeIs(end - 1);
    assertThat(limiter.tryConsume(caller(), ruleSet, 3).isAllowed()).isTrue();
    assertThat(limiter.tryConsume(caller(), ruleSet, 1).isAllowed()).isFalse();

    // Redis is half a second into the next period, the application clock is not there yet.
    redisTimeIs(end + 500);
    RateLimitResult first = limiter.tryConsume(caller(), ruleSet, 1);
    assertThat(first.isAllowed()).isTrue();
    assertThat(first.getRemainingTokens()).isEqualTo(2);
    assertThat(first.getResetTimeMillis()).isEqualTo(following);

    // It is one quota for the whole period, not a fresh one per request.
    assertThat(limiter.tryConsume(caller(), ruleSet, 2).isAllowed()).isTrue();
    assertThat(limiter.tryConsume(caller(), ruleSet, 1).isAllowed()).isFalse();
  }

  @Test
  @DisplayName("a band without a calendar period does not hold the quota back")
  void aBandWithoutACalendarPeriodDoesNotHoldTheQuotaBack() {
    RateLimitBand burst = RateLimitBand.builder(Duration.ofMinutes(1), 10).label("burst").build();
    RateLimitRuleSet ruleSet = ruleSet("burst", burst, band(QuotaPeriod.DAILY, ZONE));
    long end = nextStart(LocalDate.now(ZONE), QuotaPeriod.DAILY, ZONE);
    redisTimeIs(end - 1);
    assertThat(limiter.tryConsume(caller(), ruleSet, 3).isAllowed()).isTrue();

    redisTimeIs(end + 500);
    RateLimitResult result = limiter.tryConsume(caller(), ruleSet, 1);

    assertThat(result.getRemainingTokens()).isEqualTo(2);
    assertThat(result.getResetTimeMillis()).isEqualTo(end + Duration.ofDays(1).toMillis());
  }

  @Test
  @DisplayName("only the period that is over starts again")
  void onlyThePeriodThatIsOverStartsAgain() {
    // Two days that never end at the same moment, whatever the time of the test run.
    ZoneId other = ZoneOffset.ofHours(-12);
    long endHere = nextStart(LocalDate.now(ZONE), QuotaPeriod.DAILY, ZONE);
    long endThere = nextStart(LocalDate.now(other), QuotaPeriod.DAILY, other);
    RateLimitRuleSet ruleSet =
        ruleSet("two-days", band(QuotaPeriod.DAILY, ZONE), band(QuotaPeriod.DAILY, other));

    redisTimeIs(Math.min(endHere, endThere) - 1);
    assertThat(limiter.tryConsume(caller(), ruleSet, 2).isAllowed()).isTrue();

    redisTimeIs(Math.min(endHere, endThere) + 500);
    assertThat(limiter.tryConsume(caller(), ruleSet, 1).getRemainingTokens()).isZero();
    RateLimitResult rejected = limiter.tryConsume(caller(), ruleSet, 1);
    assertThat(rejected.isAllowed()).isFalse();
    assertThat(rejected.getResetTimeMillis()).isEqualTo(Math.max(endHere, endThere));
  }

  @Test
  @DisplayName("the second call keeps the revision and a check stays a check")
  void theSecondCallKeepsTheRevisionAndACheckStaysACheck() {
    List<RateLimitBand> bands = List.of(band(QuotaPeriod.DAILY, ZONE));
    List<String> keys = List.of("fluxgate:bucket:{boundary-revision-" + RUN_ID + "}:daily:fw");
    long end = nextStart(LocalDate.now(ZONE), QuotaPeriod.DAILY, ZONE);
    redisTimeIs(end - 1);
    assertThat(store.tryConsume(keys, bands, 3, 1).consumed()).isTrue();

    redisTimeIs(end + 500);
    assertThat(store.checkFenced(keys, bands, 1, 1, "").remainingTokens()).isEqualTo(3);
    assertThat(store.tryConsume(keys, bands, 1, 1).remainingTokens()).isEqualTo(2);
  }

  @Test
  @DisplayName("a longer window of an earlier configuration does not hide the end of the period")
  void aLongerWindowOfAnEarlierConfigurationDoesNotHideTheEndOfThePeriod() {
    RateLimitBand before =
        RateLimitBand.builder(Duration.ofDays(1000), 3)
            .label(band(QuotaPeriod.DAILY, ZONE).getLabel())
            .algorithm(RateLimitAlgorithm.FIXED_WINDOW)
            .build();
    long end = nextStart(LocalDate.now(ZONE), QuotaPeriod.DAILY, ZONE);
    redisTimeIs(end + 500);
    limiter.tryConsume(caller(), ruleSet("changed", before), 1);

    RateLimitResult result =
        limiter.tryConsume(caller(), ruleSet("changed", band(QuotaPeriod.DAILY, ZONE)), 1);

    assertThat(result.getRemainingTokens()).isEqualTo(2);
    assertThat(result.getResetTimeMillis()).isEqualTo(end + Duration.ofDays(1).toMillis());
  }

  @Test
  @DisplayName("a clock that is days behind is still an error")
  void aClockThatIsDaysBehindIsStillAnError() {
    RateLimitRuleSet ruleSet = ruleSet("days-behind", band(QuotaPeriod.DAILY, ZONE));
    redisTimeIs(System.currentTimeMillis() + Duration.ofDays(3).toMillis());

    assertThatThrownBy(() -> limiter.tryConsume(caller(), ruleSet, 1))
        .isInstanceOf(ScriptExecutionException.class)
        .hasMessageContaining("expired calendar window");
  }

  private static void redisTimeIs(long epochMillis) {
    InstrumentedScripts.setClock(provider, CLOCK_KEY, epochMillis * 1_000L);
  }

  private static long nextStart(LocalDate day, QuotaPeriod period, ZoneId zone) {
    LocalDate start;
    switch (period) {
      case DAILY:
        start = day.plusDays(1);
        break;
      case WEEKLY:
        start = day.plusDays(8L - day.getDayOfWeek().getValue());
        break;
      default:
        start = day.withDayOfMonth(1).plusMonths(1);
    }
    return start.atStartOfDay(zone).toInstant().toEpochMilli();
  }

  private static RequestContext caller() {
    return RequestContext.builder().userId("user-1").build();
  }

  private static RateLimitBand band(QuotaPeriod period, ZoneId zone) {
    return RateLimitBand.builder(Duration.ofDays(1), 3)
        .label(period + "-" + zone.getId().replace(":", ""))
        .algorithm(RateLimitAlgorithm.FIXED_WINDOW)
        .quotaPeriod(period)
        .zoneId(zone)
        .build();
  }

  private static RateLimitRuleSet ruleSet(String name, RateLimitBand... bands) {
    RateLimitRule.Builder rule =
        RateLimitRule.builder("rule").name("rule").scope(LimitScope.PER_USER);
    for (RateLimitBand band : bands) {
      rule.addBand(band);
    }
    return RateLimitRuleSet.builder("boundary-" + name + "-" + RUN_ID)
        .keyResolver(new LimitScopeKeyResolver())
        .rules(List.of(rule.build()))
        .build();
  }
}

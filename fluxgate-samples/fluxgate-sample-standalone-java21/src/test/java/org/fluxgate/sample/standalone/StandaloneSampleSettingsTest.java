package org.fluxgate.sample.standalone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.config.RateLimitRule;
import org.fluxgate.core.exception.RedisConnectionException;
import org.fluxgate.core.exception.RedisConnectionException.Phase;
import org.fluxgate.core.key.LimitScopeKeyResolver;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.core.spi.RateLimitRuleRepository;
import org.fluxgate.core.spi.RateLimitRuleSetProvider;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider.RedisMode;
import org.fluxgate.redis.store.RedisTokenBucketStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedConstruction;
import org.springframework.boot.test.autoconfigure.web.servlet.SpringBootMockMvcBuilderCustomizer;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The limiter of the sample follows the settings that the shipped configuration shows. No Redis and
 * no MongoDB is needed, a stand in provides the rules.
 */
@ExtendWith(OutputCaptureExtension.class)
class StandaloneSampleSettingsTest {

  private final RedisTokenBucketStore store = mock(RedisTokenBucketStore.class);

  private final WebApplicationContextRunner sample =
      new WebApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withUserConfiguration(StandaloneJava21Application.class)
          .withBean(RateLimitRuleRepository.class, () -> mock(RateLimitRuleRepository.class))
          .withBean(RateLimitRuleSetProvider.class, () -> id -> Optional.of(tenPerMinute(id)))
          .withPropertyValues("fluxgate.mongo.enabled=false");

  @Test
  void theModeAndTheTimeoutReachTheConnection() {
    List<Object> connection = new ArrayList<>();
    try (MockedConstruction<RedisRateLimiterConfig> ignored =
        mockConstruction(
            RedisRateLimiterConfig.class,
            (config, call) -> {
              connection.addAll(call.arguments());
              when(config.getTokenBucketStore()).thenReturn(store);
            })) {
      sample
          .withPropertyValues(
              "fluxgate.redis.uri=redis://127.0.0.1:7100",
              "fluxgate.redis.mode=cluster",
              "fluxgate.redis.timeout-ms=300")
          .run(context -> assertThat(context).hasNotFailed());
    }

    assertThat(connection)
        .contains(RedisMode.CLUSTER, List.of("redis://127.0.0.1:7100"), Duration.ofMillis(300));
  }

  @Test
  void theRetriesReachTheLimiter() {
    AtomicInteger attempts = new AtomicInteger();
    RedisTokenBucketStore unreachable =
        mock(
            RedisTokenBucketStore.class,
            call -> {
              attempts.incrementAndGet();
              throw new RedisConnectionException("Redis is down", null, Phase.CONNECT);
            });
    try (MockedConstruction<RedisRateLimiterConfig> ignored =
        mockConstruction(
            RedisRateLimiterConfig.class,
            (config, call) -> when(config.getTokenBucketStore()).thenReturn(unreachable))) {
      sample
          .withPropertyValues("fluxgate.resilience.retry.max-attempts=4")
          .run(
              context -> {
                attempts.set(0);
                assertThat(statusOf(context)).isEqualTo(503);
                assertThat(attempts).hasValue(4);
              });
    }
  }

  @ParameterizedTest
  @CsvSource({"DENY, 503", "ALLOW, 200"})
  void theFailureBehaviorAnswersWhileRedisIsDown(String behavior, int expected) {
    // Nothing listens on port 1.
    sample
        .withPropertyValues(
            "fluxgate.redis.uri=redis://127.0.0.1:1",
            "fluxgate.ratelimit.failure-behavior=" + behavior)
        .run(context -> assertThat(statusOf(context)).isEqualTo(expected));
  }

  @Test
  void theLogDoesNotShowThePassword(CapturedOutput output) {
    sample
        .withPropertyValues("fluxgate.redis.uri=redis://:pa/ss@127.0.0.1:1")
        .run(context -> assertThat(output).doesNotContain("pa/ss").contains("URI:"));
  }

  private static int statusOf(WebApplicationContext context) throws Exception {
    DefaultMockMvcBuilder http = MockMvcBuilders.webAppContextSetup(context);
    new SpringBootMockMvcBuilderCustomizer(context).customize(http);
    return http.build()
        .perform(get("/api/test/multi-filter"))
        .andReturn()
        .getResponse()
        .getStatus();
  }

  private static RateLimitRuleSet tenPerMinute(String ruleSetId) {
    return RateLimitRuleSet.builder(ruleSetId)
        .rules(
            List.of(
                RateLimitRule.builder("ten-per-minute")
                    .ruleSetId(ruleSetId)
                    .addBand(RateLimitBand.builder(Duration.ofMinutes(1), 10).build())
                    .build()))
        .keyResolver(new LimitScopeKeyResolver())
        .build();
  }
}

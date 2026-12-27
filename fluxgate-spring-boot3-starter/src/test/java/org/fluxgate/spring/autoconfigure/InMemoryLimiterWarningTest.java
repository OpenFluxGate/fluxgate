package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.stream.Collectors;
import org.fluxgate.core.ratelimiter.impl.bucket4j.Bucket4jRateLimiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Limits that stay in the memory of each instance although Redis is configured are easy to miss,
 * because every instance then allows the full limit. Say so at startup, and say what is missing.
 */
class InMemoryLimiterWarningTest {

  /** Without the Redis auto configuration, as when the Redis module is not a dependency. */
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(FluxgateRateLimiterAutoConfiguration.class));

  private Logger logger;
  private ListAppender<ILoggingEvent> appender;

  @BeforeEach
  void attach() {
    logger = (Logger) LoggerFactory.getLogger(FluxgateRateLimiterAutoConfiguration.class);
    appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void detach() {
    logger.detachAppender(appender);
  }

  private List<String> perInstance(Level level) {
    return appender.list.stream()
        .filter(e -> e.getLevel() == level)
        .map(ILoggingEvent::getFormattedMessage)
        .filter(m -> m.contains("PER INSTANCE"))
        .collect(Collectors.toList());
  }

  private void assertWarns(String... properties) {
    appender.list.clear();
    runner
        .withPropertyValues(properties)
        .run(
            context -> {
              assertThat(context).hasSingleBean(Bucket4jRateLimiter.class);
              assertThat(perInstance(Level.WARN)).hasSize(1);
              assertThat(perInstance(Level.WARN).get(0))
                  .contains("fluxgate.redis.enabled=true, mode AUTO or REDIS")
                  .contains("fluxgate-redis-ratelimiter");
              assertThat(perInstance(Level.INFO)).isEmpty();
            });
  }

  @Test
  void warnsWhenRedisIsEnabledWithoutItsModule() {
    assertWarns("fluxgate.redis.enabled=true");
  }

  @Test
  void warnsWhenTheModeKeepsTheLimitsInMemory() {
    assertWarns("fluxgate.redis.enabled=true", "fluxgate.ratelimit.mode=IN_MEMORY");
    assertThat(perInstance(Level.WARN).get(0))
        .contains("(fluxgate.ratelimit.mode=IN_MEMORY, fluxgate.redis.enabled=true)");
  }

  @Test
  void warnsWhenRedisIsTheModeButNotEnabled() {
    assertWarns("fluxgate.ratelimit.mode=REDIS");
  }

  @Test
  void onlyInformsWhenRedisIsNotConfigured() {
    runner.run(
        context -> {
          assertThat(perInstance(Level.WARN)).isEmpty();
          assertThat(perInstance(Level.INFO)).hasSize(1);
        });
  }
}

package org.fluxgate.redis.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.fluxgate.redis.connection.RedisConnectionProvider.RedisMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** A bucket key holds the key of the caller, which can be an API key, so logs must not show it. */
class RedisTokenBucketStoreLoggingTest {

  private static final long REDIS_TIME = 1_760_000_000_000_000L;
  private static final RateLimitBand BAND =
      RateLimitBand.builder(Duration.ofSeconds(60), 100).label("a:b").build();

  private final RedisConnectionProvider connection = mock(RedisConnectionProvider.class);
  private final Logger logger = (Logger) LoggerFactory.getLogger(RedisTokenBucketStore.class);
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
  private RedisTokenBucketStore store;

  @BeforeEach
  void setUp() {
    when(connection.getMode()).thenReturn(RedisMode.STANDALONE);
    when(connection.scriptLoad(anyString())).thenReturn("sha");
    store = new RedisTokenBucketStore(connection);
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(Level.DEBUG);
  }

  @AfterEach
  void tearDown() {
    logger.setLevel(null);
    logger.detachAppender(appender);
  }

  private void redisAnswers(List<Long> reply) {
    doReturn(reply).when(connection).evalsha(anyString(), any(String[].class), any(String[].class));
  }

  private void consumeRejectAndRefund(String bucketKey) {
    redisAnswers(List.of(1L, 0L, 99L, 0L, 1L, 100L, 1L, REDIS_TIME));
    store.tryConsume(bucketKey, BAND, 1);
    redisAnswers(List.of(0L, 1L, 0L, 1L, 1L, 100L, 1L, REDIS_TIME));
    store.tryConsume(bucketKey, BAND, 1);
    redisAnswers(List.of(1L));
    store.refund(List.of(bucketKey), List.of(BAND), 1, REDIS_TIME);
  }

  private List<String> lines() {
    return appender.list.stream()
        .map(ILoggingEvent::getFormattedMessage)
        .collect(Collectors.toList());
  }

  @Test
  void namesTheRuleOfABucketButNotTheCaller() {
    consumeRejectAndRefund("fluxgate:bucket:{partners:per-key:key:secret:47}11\n}:a%3Ab:fw");

    assertThat(lines())
        .hasSize(3)
        .allSatisfy(
            line ->
                assertThat(line)
                    .contains("fluxgate:bucket:{partners:per-key:***}")
                    .doesNotContain("secret", "47", "11"));
  }

  @Test
  void showsNothingOfAKeyThatHasAnotherForm() {
    for (String key :
        List.of(
            "secret",
            "a:secret",
            "{secret",
            "{a:secret",
            "a:b:secret",
            "a:secret:b",
            "secret:{a}")) {
      appender.list.clear();
      consumeRejectAndRefund(key);

      assertThat(lines())
          .as(key)
          .hasSize(3)
          .allSatisfy(line -> assertThat(line).contains("***").doesNotContain("secret"));
    }
  }
}

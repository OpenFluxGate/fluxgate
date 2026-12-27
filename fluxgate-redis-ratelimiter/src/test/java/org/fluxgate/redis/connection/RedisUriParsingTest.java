package org.fluxgate.redis.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mockStatic;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.lettuce.core.RedisClient;
import io.lettuce.core.cluster.RedisClusterClient;
import java.time.Duration;
import java.util.List;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider.RedisMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;

/** A URI that Lettuce cannot parse must not leak its credentials through the exception. */
class RedisUriParsingTest {

  private static final String SECRET = "s3cret";

  private final Logger logger = (Logger) LoggerFactory.getLogger("org.fluxgate");
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  @BeforeEach
  void attach() {
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(Level.DEBUG);
  }

  @AfterEach
  void detach() {
    logger.setLevel(null);
    logger.detachAppender(appender);
  }

  /**
   * Lettuce takes the text in front of the first slash, question mark or number sign as host. In an
   * address without a host it takes the user name and the password.
   */
  static List<String> addressesWithThePasswordAsHost() {
    return List.of(
        "redis://:s3cret/s3cret@node-7:6379",
        "redis://:s3cret/7?s3cret@node-7:6379",
        "redis://:s3cret?s3cret@node-7:6379/1",
        "redis://:s3cret#s3cret@node-7:6379",
        "redis://user-7:s3cret#s3cret@node-7:6379",
        "rediss://user-7:s3cret/s3cret@node-7:6379",
        "redis://s3cret#s3cret@node-7:6379",
        "rediss://s3cret?s3cret@node-7:6379",
        "redis://:s3cret?s3cret,s3cret@node-7:6379",
        "redis://:s3cret?clientName=s3cret@node-7:6379",
        "redis://:s3cret#s3cret@node-7:6379,redis://127.0.0.1:1",
        "redis://127.0.0.1:1,redis://s3cret?s3cret,s3cret@node-7:6379",
        "redis://127.0.0.1:1,rediss://user-7:s3cret/s3cret@node-7:6379",
        "redis-sentinel://:s3cret#s3cret@node-7:26379?sentinelMasterId=main",
        "redis-socket://:s3cret/s3cret@/tmp/node-7.sock",
        "redis://:s3cret",
        "rediss://:s3cret:6379/1",
        "redis://user-7:s3cret?timeout=5s");
  }

  @ParameterizedTest
  @MethodSource("addressesWithThePasswordAsHost")
  void noPartOfAnAddressWithThePasswordAsHostIsShown(String uri) {
    Duration timeout = Duration.ofMillis(200);
    List<Throwable> failures =
        List.of(
            catchThrowable(() -> new RedisRateLimiterConfig(uri, timeout)),
            catchThrowable(
                () ->
                    RedisConnectionFactory.create(
                        RedisMode.STANDALONE, List.of(uri, "redis://127.0.0.1:1"), timeout)),
            catchThrowable(
                () ->
                    RedisConnectionFactory.create(
                        RedisMode.CLUSTER, List.of("redis://127.0.0.1:1", uri), timeout)));

    assertThat(appender.list)
        .isNotEmpty()
        .extracting(ILoggingEvent::getFormattedMessage)
        .allSatisfy(line -> assertThat(line).doesNotContain(SECRET, "user-7", "node-7"));
    for (Throwable failure : failures) {
      assertNoSecretInChain(failure);
      assertThat(failure)
          .isExactlyInstanceOf(IllegalArgumentException.class)
          .hasNoCause()
          .hasMessageStartingWith("Invalid Redis URI: the ")
          .hasMessageNotContainingAny("user-7", "node-7", "127.0.0.1");
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "node1:6379",
        "node1:6379,node2:6379",
        "redis://node1:6379,node2:6379",
        "redis://node1:6379,redis://node2:6379,node3:6379"
      })
  void theErrorAboutANodeWithoutASchemeAsksForOne(String uri) {
    assertThat(catchThrowable(() -> RedisConnectionFactory.create(uri)))
        .isExactlyInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Every node needs its own scheme");
  }

  @Test
  void aPasswordAsHostNeverReachesAClient() {
    try (MockedStatic<RedisClient> standalone = mockStatic(RedisClient.class);
        MockedStatic<RedisClusterClient> cluster = mockStatic(RedisClusterClient.class)) {
      for (String uri : addressesWithThePasswordAsHost()) {
        catchThrowable(() -> RedisConnectionFactory.create(uri));
      }

      standalone.verifyNoInteractions();
      cluster.verifyNoInteractions();
    }
  }

  @Test
  @DisplayName("Standalone: an unparseable URI is reported masked, without the password")
  void standaloneParseFailureIsMasked() {
    Throwable thrown =
        catchThrowable(() -> new StandaloneRedisConnection("redis://:" + SECRET + "@ho st:6379"));

    assertThat(thrown).isInstanceOf(IllegalArgumentException.class);
    assertNoSecretInChain(thrown);
  }

  @Test
  @DisplayName("Cluster: an unparseable node URI is reported masked, without the password")
  void clusterParseFailureIsMasked() {
    Throwable thrown =
        catchThrowable(
            () ->
                new ClusterRedisConnection(
                    List.of("redis://:" + SECRET + "@[bad", "redis://127.0.0.1:1"),
                    Duration.ofMillis(200)));

    assertThat(thrown).isInstanceOf(IllegalArgumentException.class);
    assertNoSecretInChain(thrown);
  }

  private static void assertNoSecretInChain(Throwable thrown) {
    for (Throwable t = thrown; t != null; t = t.getCause()) {
      assertThat(String.valueOf(t.getMessage())).doesNotContain(SECRET);
      for (Throwable suppressed : t.getSuppressed()) {
        assertThat(String.valueOf(suppressed.getMessage())).doesNotContain(SECRET);
      }
    }
  }
}

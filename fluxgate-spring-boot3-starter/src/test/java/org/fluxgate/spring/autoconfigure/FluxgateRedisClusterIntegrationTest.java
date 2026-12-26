package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.UUID;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.exception.RedisUnavailableException;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.core.ratelimiter.RateLimiter;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider.RedisMode;
import org.fluxgate.spring.support.RedisTestTarget;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * The starter against a real Redis Cluster and a real standalone server.
 *
 * <p>Without a cluster the first test is skipped, or fails when {@code
 * -Dfluxgate.redis.cluster.require=true} is set, as in the Redis module.
 */
class FluxgateRedisClusterIntegrationTest {

  private static final RateLimitBand BAND =
      RateLimitBand.builder(Duration.ofMinutes(1), 10).label("per-minute").build();

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(FluxgateRedisAutoConfiguration.class))
          .withPropertyValues("fluxgate.redis.enabled=true", "fluxgate.redis.mode=cluster");

  @Test
  @DisplayName("cluster mode with one seed node serves the keys of every node")
  void oneSeedNodeServesTheKeysOfEveryNode() {
    contextRunner
        .withPropertyValues(
            "fluxgate.redis.uri=" + setting("cluster.uri", "redis://127.0.0.1:7100"))
        .run(
            context -> {
              RedisRateLimiterConfig config;
              try {
                config = context.getBean(RedisRateLimiterConfig.class);
              } catch (RuntimeException e) {
                if (Boolean.parseBoolean(setting("cluster.require", "false"))) {
                  throw e;
                }
                Assumptions.abort("No Redis Cluster: " + e.getMessage());
                return;
              }
              assertThat(config.getMode()).isEqualTo(RedisMode.CLUSTER);
              String run = UUID.randomUUID().toString();
              for (int i = 0; i < 50; i++) {
                assertThat(
                        config.getTokenBucketStore().tryConsume(run + ":" + i, BAND, 1).consumed())
                    .isTrue();
              }
            });
  }

  @Test
  @DisplayName("cluster mode for a standalone server says which setting is wrong")
  void aStandaloneServerIsNamedAsTheCause() {
    contextRunner
        .withPropertyValues("fluxgate.redis.uri=" + RedisTestTarget.uri())
        .run(
            context ->
                assertThatThrownBy(
                        () ->
                            context
                                .getBean(RateLimiter.class)
                                .tryConsume(null, mock(RateLimitRuleSet.class), 1))
                    .isInstanceOf(RedisUnavailableException.class)
                    .hasMessageContaining("set fluxgate.redis.mode to standalone or auto"));
  }

  /** The first node of a {@code fluxgate.redis.*} test setting, from -D or the environment. */
  private static String setting(String name, String defaultValue) {
    String property = "fluxgate.redis." + name;
    String value = System.getProperty(property);
    if (value == null) {
      value = System.getenv(property.toUpperCase().replace('.', '_'));
    }
    return value == null || value.trim().isEmpty() ? defaultValue : value.split(",")[0].trim();
  }
}

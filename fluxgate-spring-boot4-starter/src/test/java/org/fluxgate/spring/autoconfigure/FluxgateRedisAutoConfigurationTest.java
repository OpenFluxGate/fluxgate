package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.core.env.StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.fluxgate.redis.connection.RedisUriUtils;
import org.fluxgate.spring.properties.FluxgateProperties;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * Tests for {@link FluxgateRedisAutoConfiguration}.
 *
 * <p>Tests the conditional behavior and property binding of Redis auto-configuration. Full Redis
 * integration tests require a running server and are handled separately.
 */
class FluxgateRedisAutoConfigurationTest {

  @Configuration
  @EnableConfigurationProperties(FluxgateProperties.class)
  static class TestConfig {}

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(FluxgateRedisAutoConfiguration.class))
          .withUserConfiguration(TestConfig.class);

  @Test
  void shouldDelegateUriMaskingToTheRedisModule() {
    // N-10: the starter used to mask with its own regex, which let
    // "redis://h:6379?password=SECRET" through in clear text and mangled the tail of URIs whose
    // password contained an '@'. RedisUriUtils parses with Lettuce and renders host:port[/db] only,
    // which is what SECURITY.md promises.
    assertThat(FluxgateRedisAutoConfiguration.class.getDeclaredMethods())
        .extracting(Method::getName)
        .doesNotContain("maskUri");

    assertThat(RedisUriUtils.mask("redis://h:6379?password=SECRET"))
        .doesNotContain("SECRET")
        .isEqualTo("h:6379");
    assertThat(RedisUriUtils.mask("redis://user:p@ssw0rd@h:6379/2"))
        .doesNotContain("ssw0rd")
        .doesNotContain("user");
  }

  @Test
  void shouldNotCreateBeansByDefault() {
    // Default: fluxgate.redis.enabled is false
    contextRunner.run(
        context -> {
          assertThat(context).hasSingleBean(FluxgateProperties.class);
          FluxgateProperties props = context.getBean(FluxgateProperties.class);
          assertThat(props.getRedis().isEnabled()).isFalse();
        });
  }

  @Test
  void shouldNotCreateBeansWhenRedisDisabled() {
    contextRunner
        .withPropertyValues("fluxgate.redis.enabled=false")
        .run(
            context -> {
              FluxgateProperties props = context.getBean(FluxgateProperties.class);
              assertThat(props.getRedis().isEnabled()).isFalse();
            });
  }

  @Test
  void shouldBindRedisProperties() {
    contextRunner
        .withPropertyValues(
            "fluxgate.redis.enabled=false", // Don't try to connect
            "fluxgate.redis.uri=redis://localhost:6379")
        .run(
            context -> {
              FluxgateProperties props = context.getBean(FluxgateProperties.class);
              assertThat(props.getRedis().getUri()).isEqualTo("redis://localhost:6379");
            });
  }

  @Test
  void shouldBindCustomRedisUri() {
    contextRunner
        .withPropertyValues(
            "fluxgate.redis.enabled=false", // Don't try to connect
            "fluxgate.redis.uri=redis://redis-master.prod:6379")
        .run(
            context -> {
              FluxgateProperties props = context.getBean(FluxgateProperties.class);
              assertThat(props.getRedis().getUri()).isEqualTo("redis://redis-master.prod:6379");
            });
  }

  @Test
  void shouldBindRedisPropertiesWithAuthUri() {
    contextRunner
        .withPropertyValues(
            "fluxgate.redis.enabled=false", // Don't try to connect
            "fluxgate.redis.uri=redis://user:password@redis.cluster.local:6379/0")
        .run(
            context -> {
              FluxgateProperties props = context.getBean(FluxgateProperties.class);
              assertThat(props.getRedis().getUri())
                  .isEqualTo("redis://user:password@redis.cluster.local:6379/0");
            });
  }

  @Test
  void shouldBindRedissSslUri() {
    contextRunner
        .withPropertyValues(
            "fluxgate.redis.enabled=false", // Don't try to connect
            "fluxgate.redis.uri=rediss://secure-redis.prod:6379")
        .run(
            context -> {
              FluxgateProperties props = context.getBean(FluxgateProperties.class);
              assertThat(props.getRedis().getUri()).startsWith("rediss://");
            });
  }

  @Test
  void shouldHaveCorrectDefaultValues() {
    contextRunner
        .withInitializer(
            context ->
                context
                    .getEnvironment()
                    .getPropertySources()
                    .remove(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
        .run(
            context -> {
              FluxgateProperties props = context.getBean(FluxgateProperties.class);
              assertThat(props.getRedis().isEnabled()).isFalse();
              assertThat(props.getRedis().getUri()).isEqualTo("redis://localhost:6379");
            });
  }

  @Test
  void explicitClusterModeConnectsToTheClusterThroughASingleSeedUri() {
    List<List<?>> arguments = constructorArguments("cluster", "redis://127.0.0.1:7100");

    assertThat(arguments).hasSize(1);
    assertThat(arguments.get(0).get(0)).isEqualTo(RedisConnectionProvider.RedisMode.CLUSTER);
    assertThat(arguments.get(0).get(1)).isEqualTo(List.of("redis://127.0.0.1:7100"));
  }

  @Test
  void autoModeKeepsDetectingTheModeFromTheUri() {
    List<List<?>> single = constructorArguments("auto", "redis://127.0.0.1:6379");
    List<List<?>> nodes =
        constructorArguments("auto", "redis://127.0.0.1:7100,redis://127.0.0.1:7101");

    assertThat(single.get(0).get(0)).isEqualTo("redis://127.0.0.1:6379");
    assertThat(nodes.get(0).get(0)).isEqualTo(RedisConnectionProvider.RedisMode.CLUSTER);
    assertThat(nodes.get(0).get(1))
        .isEqualTo(List.of("redis://127.0.0.1:7100", "redis://127.0.0.1:7101"));
  }

  @Test
  void clusterModePassesOnTheTimeoutAndTheMaximumBucketTtl() {
    FluxgateProperties properties = new FluxgateProperties();
    properties.getRedis().setMode("cluster");
    properties.getRedis().setUri("redis://127.0.0.1:7100");
    properties.getRedis().setTimeoutMs(1234);
    properties.getRedis().setMaxBucketTtl(Duration.ofDays(2));

    List<?> arguments = constructorArguments(properties).get(0);

    assertThat(arguments.get(2)).isEqualTo(Duration.ofMillis(1234));
    assertThat(arguments.get(3)).isEqualTo(Duration.ofDays(2));
  }

  /** Builds the limiter configuration bean and returns the arguments of each constructor call. */
  private static List<List<?>> constructorArguments(String mode, String uri) {
    FluxgateProperties properties = new FluxgateProperties();
    properties.getRedis().setMode(mode);
    properties.getRedis().setUri(uri);
    return constructorArguments(properties);
  }

  private static List<List<?>> constructorArguments(FluxgateProperties properties) {
    List<List<?>> arguments = new ArrayList<>();
    try (MockedConstruction<RedisRateLimiterConfig> ignored =
        Mockito.mockConstruction(
            RedisRateLimiterConfig.class,
            (config, context) -> arguments.add(context.arguments()))) {
      new FluxgateRedisAutoConfiguration(properties).fluxgateRedisConfig();
    }
    return arguments;
  }
}

package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import org.fluxgate.core.ratelimiter.RateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OptionalModulesTest {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  FluxgateMongoAutoConfiguration.class,
                  FluxgateRedisAutoConfiguration.class,
                  FluxgateRateLimiterAutoConfiguration.class,
                  FluxgateActuatorAutoConfiguration.class,
                  FluxgateMetricsAutoConfiguration.class,
                  FluxgateAopExceptionHandlerAutoConfiguration.class))
          .withPropertyValues("fluxgate.redis.enabled=true", "fluxgate.mongo.enabled=true");

  @Test
  void driversWithoutAdaptersDoNotRegisterBackendComponents() {
    runner
        .withClassLoader(
            new FilteredClassLoader("org.fluxgate.redis", "org.fluxgate.adapter.mongo"))
        .run(
            context -> {
              assertThat(context)
                  .hasNotFailed()
                  .hasSingleBean(RateLimiter.class)
                  .doesNotHaveBean("fluxgateRedisConfig")
                  .doesNotHaveBean("fluxgateMongoDatabase");
            });
  }

  @Test
  void optionalDriversAndObservabilityMayAllBeAbsent() {
    runner
        .withClassLoader(
            new FilteredClassLoader(
                "io.lettuce",
                "com.mongodb",
                "io.micrometer",
                "org.springframework.boot.health",
                "org.aspectj",
                "org.springframework.web.servlet"))
        .run(
            context -> {
              assertThat(context)
                  .hasNotFailed()
                  .hasSingleBean(RateLimiter.class)
                  .doesNotHaveBean("fluxgateHealthIndicator")
                  .doesNotHaveBean("fluxgateMetrics")
                  .doesNotHaveBean("fluxgateRedisConfig")
                  .doesNotHaveBean("fluxgateMongoDatabase");
            });
  }

  @Test
  void applicationHealthIndicatorWins() {
    runner
        .withPropertyValues("fluxgate.redis.enabled=false", "fluxgate.mongo.enabled=false")
        .withBean(
            "fluxgateHealthIndicator", HealthIndicator.class, () -> () -> Health.unknown().build())
        .run(
            context ->
                assertThat(context)
                    .hasSingleBean(HealthIndicator.class)
                    .doesNotHaveBean(org.fluxgate.spring.actuator.FluxgateHealthIndicator.class));
  }
}

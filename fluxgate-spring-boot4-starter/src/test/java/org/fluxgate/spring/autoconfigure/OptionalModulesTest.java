package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import org.fluxgate.core.ratelimiter.RateLimiter;
import org.fluxgate.core.reload.RuleReloadStrategy;
import org.fluxgate.core.spi.RateLimitRuleSetProvider;
import org.fluxgate.spring.actuator.FluxgateHealthIndicator;
import org.fluxgate.spring.reload.strategy.PollingReloadStrategy;
import org.fluxgate.spring.rule.PropertiesRuleSetProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.LazyInitializationBeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.OverridingClassLoader;

/** An application can have a driver without the FluxGate module for it, or neither of them. */
@ExtendWith(OutputCaptureExtension.class)
class OptionalModulesTest {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  FluxgateMongoAutoConfiguration.class,
                  FluxgateRedisAutoConfiguration.class,
                  FluxgateRateLimiterAutoConfiguration.class,
                  FluxgateReloadAutoConfiguration.class,
                  FluxgateActuatorAutoConfiguration.class,
                  FluxgateMetricsAutoConfiguration.class,
                  FluxgateAopExceptionHandlerAutoConfiguration.class))
          .withPropertyValues("fluxgate.redis.enabled=true", "fluxgate.mongo.enabled=true");

  private final ApplicationContextRunner withoutMongoModule =
      runner
          .withClassLoader(new FilteredClassLoader("org.fluxgate.adapter.mongo"))
          .withPropertyValues("fluxgate.redis.enabled=false");

  private static final String NO_MONGO_MODULE = "fluxgate-mongo-adapter dependency is missing";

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
  void reloadPollsWhenOnlyTheRedisModuleIsMissing(CapturedOutput output) {
    ApplicationContextRunner withoutRedisModule =
        runner
            .withClassLoader(new FilteredClassLoader("org.fluxgate.redis"))
            .withBean(RateLimitRuleSetProvider.class, () -> ruleSetId -> Optional.empty())
            .withPropertyValues(
                "fluxgate.mongo.enabled=false", "fluxgate.reload.pubsub.secret=only-for-this-test");
    for (String strategy : List.of("AUTO", "PUBSUB")) {
      withoutRedisModule
          .withPropertyValues("fluxgate.reload.strategy=" + strategy)
          .run(
              context ->
                  assertThat(context)
                      .hasNotFailed()
                      .getBean(RuleReloadStrategy.class)
                      .isInstanceOf(PollingReloadStrategy.class));
    }
    assertThat(output)
        .containsOnlyOnce("fluxgate-redis-ratelimiter dependency is missing")
        .contains("AUTO strategy: Redis is not enabled or its module is missing");
  }

  /**
   * The application registers the configuration itself here. If one of its conditions named a class
   * of the missing module, the start would fail.
   */
  @Test
  void reloadNamesNoClassOfAMissingRedisModule(CapturedOutput output) throws Exception {
    // Loads the starter once more, because the test itself has the module on its class path.
    ClassLoader withoutRedisModule =
        new OverridingClassLoader(new FilteredClassLoader("org.fluxgate.redis")) {
          @Override
          protected boolean isEligibleForOverriding(String className) {
            return className.startsWith("org.fluxgate.spring.");
          }
        };
    Class<?> reload = withoutRedisModule.loadClass(FluxgateReloadAutoConfiguration.class.getName());
    new ApplicationContextRunner()
        .withClassLoader(withoutRedisModule)
        .withUserConfiguration(reload)
        .run(context -> assertThat(context).hasNotFailed());
    assertThat(output).doesNotContain("TypeNotPresentException");
  }

  /** The rules of the configuration apply, so nothing else shows that the others are missing. */
  @Test
  void namesTheMissingMongoModuleNextToConfiguredRules(CapturedOutput output) {
    withoutMongoModule
        .withPropertyValues(
            "fluxgate.ratelimit.rule-sets[0].id=api",
            "fluxgate.ratelimit.rule-sets[0].rules[0].id=per-caller",
            "fluxgate.ratelimit.rule-sets[0].rules[0].bands[0].capacity=10",
            "fluxgate.ratelimit.rule-sets[0].rules[0].bands[0].window=1m")
        .run(
            context -> {
              assertThat(context).hasNotFailed().hasSingleBean(PropertiesRuleSetProvider.class);
              assertThat(output).containsOnlyOnce(NO_MONGO_MODULE);
              assertThat(output)
                  .containsPattern(
                      "WARN .*" + NO_MONGO_MODULE + ". No rules are read from MongoDB");
              assertThat(context.getBean(FluxgateHealthIndicator.class).health().getStatus())
                  .hasToString("DEGRADED");
            });
  }

  @Test
  void namesTheMissingMongoModuleWithoutRulesAndWithLazyInitialization(CapturedOutput output) {
    withoutMongoModule
        .withInitializer(
            context ->
                context.addBeanFactoryPostProcessor(
                    new LazyInitializationBeanFactoryPostProcessor()))
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(output).containsOnlyOnce(NO_MONGO_MODULE);
            });
  }

  @Test
  void staysQuietWhenMongoIsOffOrItsModuleIsThere(CapturedOutput output) {
    withoutMongoModule
        .withPropertyValues("fluxgate.mongo.enabled=false")
        .run(context -> assertThat(context).hasNotFailed());
    new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(FluxgateRateLimiterAutoConfiguration.class))
        .withPropertyValues("fluxgate.mongo.enabled=true")
        .run(context -> assertThat(context).hasNotFailed());
    assertThat(output).doesNotContain(NO_MONGO_MODULE);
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
                    .doesNotHaveBean(FluxgateHealthIndicator.class));
  }
}

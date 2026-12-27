package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.Optional;
import org.fluxgate.core.spi.RateLimitRuleSetProvider;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.spring.actuator.FluxgateHealthIndicator;
import org.fluxgate.spring.handler.LazyRedisRateLimiter;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Lettuce takes the text in front of the first slash, question mark or number sign as host. In a
 * password that is not encoded this text is the start of the password. In an address without a host
 * it is the user name and the password. Logs, exceptions and the health endpoint name the host, so
 * FluxGate must refuse such an address before it connects.
 */
@ExtendWith(OutputCaptureExtension.class)
class RefusedRedisAddressTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "redis://:s3cr3t#pa55@node-7:6379",
        "rediss://user-7:s3cr3t?pa55@node-7:6379",
        "redis://s3cr3t/7?pa55@node-7:6379",
        "redis://:s3cr3t?pa55,pa55@node-7:6379",
        "redis://node-8:6379,redis://user-7:s3cr3t#pa55@node-7:6379",
        "redis://user-7:s3cr3t",
        "redis://:s3cr3t:6379"
      })
  void noPartOfTheAddressIsShown(String uri, CapturedOutput output) {
    String shown = shownFor(uri, output);

    assertThat(shown).doesNotContain("s3cr3t", "pa55", "user-7", "node-7", "node-8");
    String reason = "IllegalArgumentException: Invalid Redis URI: the ";
    assertThat(shown)
        .contains("URI: <unparseable redis uri>")
        .contains("FluxGate Redis rate limiter is not connected yet: " + reason)
        .contains("Redis rate limiter is not ready yet: " + reason)
        .contains("rateLimiter.lastError=" + reason)
        .containsPattern("Failed to subscribe to Redis channel: .*\\s+java.lang." + reason);
  }

  @ParameterizedTest
  @ValueSource(strings = {"node-7:6379", "redis://node-8:6379,node-7:6379"})
  void aNodeWithoutASchemeIsNamedAsTheReason(String uri, CapturedOutput output) {
    String shown = shownFor(uri, output);

    String reason = "IllegalArgumentException: Invalid Redis URI .*Every node needs its own scheme";
    assertThat(shown)
        .containsPattern("FluxGate Redis rate limiter is not connected yet: " + reason)
        .containsPattern("Failed to subscribe to Redis channel: .*\\s+java.lang." + reason);
  }

  /** Starts an application with this address and collects its exceptions, health and log. */
  private static String shownFor(String uri, CapturedOutput output) {
    StringBuilder shown = new StringBuilder();
    new ApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                FluxgateRedisAutoConfiguration.class,
                FluxgateReloadAutoConfiguration.class,
                FluxgateActuatorAutoConfiguration.class))
        .withBean(RateLimitRuleSetProvider.class, () -> ruleSetId -> Optional.empty())
        .withPropertyValues(
            "fluxgate.redis.enabled=true",
            "fluxgate.redis.uri=" + uri,
            "fluxgate.redis.timeout-ms=200",
            "fluxgate.reload.strategy=PUBSUB",
            "fluxgate.reload.pubsub.secret=" + "x".repeat(32),
            "fluxgate.reload.pubsub.retry-on-failure=false",
            "fluxgate.actuator.health.include-endpoint-details=true")
        .run(
            context -> {
              Throwable connect =
                  catchThrowable(() -> context.getBean(RedisRateLimiterConfig.class));
              for (Throwable t = connect; t != null; t = t.getCause()) {
                shown.append(t).append('\n');
              }
              LazyRedisRateLimiter limiter = context.getBean(LazyRedisRateLimiter.class);
              shown.append(catchThrowable(() -> limiter.tryConsume(null, null, 1))).append('\n');
              shown.append(context.getBean(FluxgateHealthIndicator.class).health().getDetails());
            });
    return shown.append(output.getAll()).toString();
  }
}

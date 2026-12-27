package org.fluxgate.sample.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockConstruction;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider.RedisMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.MockedConstruction;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The connection of the sample follows the settings that the shipped configuration offers. The
 * sample cannot start here because there is no Redis, but it has read its settings by then.
 */
@ExtendWith(OutputCaptureExtension.class)
class RedisSampleSettingsTest {

  private final ApplicationContextRunner sample =
      new ApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withUserConfiguration(RedisSampleApplication.class);

  @Test
  void theModeAndTheTimeoutReachTheConnection() {
    List<Object> connection = new ArrayList<>();
    try (MockedConstruction<RedisRateLimiterConfig> ignored =
        mockConstruction(
            RedisRateLimiterConfig.class, (config, call) -> connection.addAll(call.arguments()))) {
      sample
          .withPropertyValues(
              "fluxgate.redis.uri=redis://127.0.0.1:7100",
              "fluxgate.redis.mode=cluster",
              "fluxgate.redis.timeout-ms=300")
          .run(context -> {});
    }

    assertThat(connection)
        .contains(RedisMode.CLUSTER, List.of("redis://127.0.0.1:7100"), Duration.ofMillis(300));
  }

  @Test
  void theLogDoesNotShowThePassword(CapturedOutput output) {
    sample
        .withPropertyValues("fluxgate.redis.uri=redis://:pa/ss@127.0.0.1:1")
        .run(context -> assertThat(output).doesNotContain("pa/ss").contains("URI:"));
  }
}

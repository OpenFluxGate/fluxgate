package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.util.Arrays;
import org.fluxgate.redis.connection.RedisConnectionFactory;
import org.fluxgate.redis.connection.RedisConnectionProvider.RedisMode;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Lives here because the Redis module has no logging backend in its tests. */
@ExtendWith(OutputCaptureExtension.class)
class RedisConnectionFactoryLoggingTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "redis://:first-secret@127.0.0.1:1/2",
        "redis://first-user:first-secret@127.0.0.1:1/2",
        "redis://127.0.0.1:1/2?password=first-secret"
      })
  void severalAddressesInStandaloneModeNeverShowAPassword(String firstUri, CapturedOutput output) {
    // Nothing listens on port 1, so the call fails right after the warning.
    Throwable failure =
        catchThrowable(
            () ->
                RedisConnectionFactory.create(
                    RedisMode.STANDALONE,
                    Arrays.asList(firstUri, "redis://:second-secret@127.0.0.1:2"),
                    Duration.ofSeconds(2)));

    assertThat(failure).isNotNull();
    assertThat(output.getAll())
        .contains("Multiple URIs provided for standalone mode, using first: 127.0.0.1:1/2")
        .doesNotContain("first-secret", "second-secret");
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      assertThat(String.valueOf(cause.getMessage())).doesNotContain("first-secret");
    }
  }
}

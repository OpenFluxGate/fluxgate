package org.fluxgate.testkit.support;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("RateLimitHeaderAssertions")
class RateLimitHeaderAssertionsTest {

  private static Map<String, List<String>> headers(String... namesAndValues) {
    Map<String, List<String>> headers = new HashMap<>();
    for (int i = 0; i < namesAndValues.length; i += 2) {
      headers.put(namesAndValues[i], Collections.singletonList(namesAndValues[i + 1]));
    }
    return headers;
  }

  @Test
  @DisplayName("a 429 with a whole number of seconds passes, whatever the header case")
  void rejectedPasses() {
    assertThatCode(() -> RateLimitHeaderAssertions.assertRejected(429, headers("retry-after", "3")))
        .doesNotThrowAnyException();
    Function<String, String> lookup = name -> "Retry-After".equals(name) ? "1" : null;
    assertThatCode(() -> RateLimitHeaderAssertions.assertRejected(429, lookup))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("a rejection fails on the wrong status, a missing or a non numeric Retry-After")
  void rejectedFails() {
    assertThatThrownBy(
            () -> RateLimitHeaderAssertions.assertRejected(503, headers("Retry-After", "3")))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("HTTP status of a rate limited request");
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertRejected(429, headers()))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("Retry-After header");
    assertThatThrownBy(
            () ->
                RateLimitHeaderAssertions.assertRejected(
                    429, headers("Retry-After", "Wed, 21 Oct 2015 07:28:00 GMT")))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("whole seconds");
    assertThatThrownBy(
            () -> RateLimitHeaderAssertions.assertRejected(429, headers("Retry-After", "0")))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("Retry-After seconds");
  }

  @Test
  @DisplayName("an unavailable answer checks Retry-After only when the delay is known")
  void unavailable() {
    assertThatCode(
            () ->
                RateLimitHeaderAssertions.assertUnavailable(503, headers("Retry-After", "5"), true))
        .doesNotThrowAnyException();
    assertThatCode(() -> RateLimitHeaderAssertions.assertUnavailable(503, headers(), false))
        .doesNotThrowAnyException();
    assertThatThrownBy(
            () ->
                RateLimitHeaderAssertions.assertUnavailable(
                    503, headers("Retry-After", "5"), false))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("without a known delay");
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertUnavailable(429, headers(), false))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("unavailable rate limiter");
  }

  @Test
  @DisplayName("Retry-After bounds are inclusive")
  void retryAfterBounds() {
    Map<String, List<String>> headers = headers("Retry-After", "60");

    assertThatCode(() -> RateLimitHeaderAssertions.assertRetryAfterSeconds(headers, 60, 60))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertRetryAfterSeconds(headers, 1, 59))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  @DisplayName("standard headers compare the limit and, unless negative, the remaining count")
  void standardHeaders() {
    Map<String, List<String>> headers =
        headers("RateLimit-Limit", "10", "RateLimit-Remaining", "0");

    assertThatCode(() -> RateLimitHeaderAssertions.assertStandardHeaders(headers, 10, 0))
        .doesNotThrowAnyException();
    assertThatCode(() -> RateLimitHeaderAssertions.assertStandardHeaders(headers, 10, -1))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertStandardHeaders(headers, 10, 1))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("RateLimit-Remaining");
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertStandardHeaders(headers(), 10, -1))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("RateLimit-Limit");
  }

  @Test
  @DisplayName("the first of several header values counts, and an empty list means absent")
  void multipleAndEmptyValues() {
    Map<String, List<String>> several = new HashMap<>();
    several.put("Retry-After", Arrays.asList("2", "9"));
    Map<String, List<String>> empty = new HashMap<>();
    empty.put("Retry-After", Collections.emptyList());

    assertThatCode(() -> RateLimitHeaderAssertions.assertRetryAfterSeconds(several, 2, 2))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertRejected(429, empty))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("Retry-After header");
  }

  @Test
  @DisplayName("the problem document status member is read from the text")
  void problemStatus() {
    assertThatCode(
            () ->
                RateLimitHeaderAssertions.assertProblemStatus(
                    "{\"type\":\"about:blank\",\"status\" : 429}", 429))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertProblemStatus("{\"status\":503}", 429))
        .isInstanceOf(AssertionError.class);
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertProblemStatus("{}", 429))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("status member");
    assertThatThrownBy(() -> RateLimitHeaderAssertions.assertProblemStatus(null, 429))
        .isInstanceOf(AssertionError.class);
  }
}

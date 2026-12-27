package org.fluxgate.testkit.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fluxgate.core.constants.FluxgateConstants.Headers;

/**
 * Framework neutral assertions for the HTTP answer of a rate limit decision. They take the status,
 * the response headers as a map or a lookup function, and the body as a string, so the same
 * assertion works with MockMvc, WebTestClient, RestTestClient, a servlet mock response or a real
 * HTTP client. Header names are matched without regard to case, as HTTP requires. The testkit still
 * depends on nothing but FluxGate core.
 */
public final class RateLimitHeaderAssertions {

  private static final Pattern PROBLEM_STATUS = Pattern.compile("\"status\"\\s*:\\s*(\\d{3})");

  private RateLimitHeaderAssertions() {}

  /**
   * Asserts a 429 answer with a positive whole number of seconds in Retry After. The status must be
   * 429 and the Retry After header must hold a positive integer, which is what the FluxGate filter,
   * the aspect and the default exception mapping write.
   */
  public static void assertRejected(int status, Map<String, ? extends Collection<String>> headers) {
    assertRejected(status, lookup(headers));
  }

  /** Same as the map variant, for clients that expose headers through a lookup function. */
  public static void assertRejected(int status, Function<String, String> header) {
    assertThat(status).as("HTTP status of a rate limited request").isEqualTo(429);
    assertRetryAfterSeconds(header, 1, Long.MAX_VALUE);
  }

  /**
   * Asserts a 503 answer of an unavailable rate limiter. When the expected delay is known, Retry
   * After must be present and positive. Otherwise it must be absent, because FluxGate never invents
   * a delay it does not know.
   */
  public static void assertUnavailable(
      int status, Map<String, ? extends Collection<String>> headers, boolean delayKnown) {
    assertUnavailable(status, lookup(headers), delayKnown);
  }

  /** Same as the map variant, for clients that expose headers through a lookup function. */
  public static void assertUnavailable(
      int status, Function<String, String> header, boolean delayKnown) {
    assertThat(status).as("HTTP status of an unavailable rate limiter").isEqualTo(503);
    if (delayKnown) {
      assertRetryAfterSeconds(header, 1, Long.MAX_VALUE);
    } else {
      assertThat(header.apply(Headers.RETRY_AFTER))
          .as("Retry-After without a known delay")
          .isNull();
    }
  }

  /** Asserts that Retry After holds a whole number of seconds within the given bounds. */
  public static void assertRetryAfterSeconds(
      Map<String, ? extends Collection<String>> headers, long minSeconds, long maxSeconds) {
    assertRetryAfterSeconds(lookup(headers), minSeconds, maxSeconds);
  }

  /** Same as the map variant, for clients that expose headers through a lookup function. */
  public static void assertRetryAfterSeconds(
      Function<String, String> header, long minSeconds, long maxSeconds) {
    String value = header.apply(Headers.RETRY_AFTER);
    assertThat(value).as("Retry-After header").isNotNull();
    assertThat(value.trim()).as("Retry-After in whole seconds").matches("\\d+");
    assertThat(Long.parseLong(value.trim()))
        .as("Retry-After seconds")
        .isBetween(minSeconds, maxSeconds);
  }

  /**
   * Asserts the IETF draft headers RateLimit Limit and RateLimit Remaining. Pass a negative
   * remaining value to check only the limit.
   */
  public static void assertStandardHeaders(
      Map<String, ? extends Collection<String>> headers, long limit, long remaining) {
    assertStandardHeaders(lookup(headers), limit, remaining);
  }

  /** Same as the map variant, for clients that expose headers through a lookup function. */
  public static void assertStandardHeaders(
      Function<String, String> header, long limit, long remaining) {
    assertThat(header.apply(Headers.STANDARD_RATE_LIMIT_LIMIT))
        .as("RateLimit-Limit header")
        .isEqualTo(Long.toString(limit));
    if (remaining >= 0) {
      assertThat(header.apply(Headers.STANDARD_RATE_LIMIT_REMAINING))
          .as("RateLimit-Remaining header")
          .isEqualTo(Long.toString(remaining));
    }
  }

  /**
   * Asserts an RFC 9457 problem document with the expected status member. The body is read as text,
   * so the assertion needs no JSON library. It checks the status member only, because applications
   * can change the rest of the default body template.
   */
  public static void assertProblemStatus(String body, int expectedStatus) {
    assertThat(body).as("problem document").isNotNull();
    Matcher matcher = PROBLEM_STATUS.matcher(body);
    assertThat(matcher.find()).as("status member in problem document %s", body).isTrue();
    assertThat(Integer.parseInt(matcher.group(1)))
        .as("status member in problem document %s", body)
        .isEqualTo(expectedStatus);
  }

  private static Function<String, String> lookup(
      Map<String, ? extends Collection<String>> headers) {
    Objects.requireNonNull(headers, "headers must not be null");
    return name -> {
      for (Map.Entry<String, ? extends Collection<String>> entry : headers.entrySet()) {
        if (entry.getKey() != null
            && entry.getKey().toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT))) {
          Collection<String> values = entry.getValue();
          if (values == null || values.isEmpty()) {
            return null;
          }
          return values instanceof List ? ((List<String>) values).get(0) : values.iterator().next();
        }
      }
      return null;
    };
  }
}

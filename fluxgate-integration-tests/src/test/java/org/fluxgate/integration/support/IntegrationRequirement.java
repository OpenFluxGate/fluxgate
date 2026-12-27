package org.fluxgate.integration.support;

import org.junit.jupiter.api.Assumptions;

/**
 * Decides whether a missing Redis or MongoDB target skips an integration test or fails it. On a
 * developer machine without Docker the tests skip. CI starts its own service containers and sets
 * fluxgate.it.require to true, so a target that disappears turns the build red instead of letting
 * every test skip.
 */
public final class IntegrationRequirement {

  /** System property that makes a missing target a failure. */
  public static final String REQUIRE_PROPERTY = "fluxgate.it.require";

  /** Environment variable read when the system property is absent. */
  public static final String REQUIRE_ENV = "FLUXGATE_IT_REQUIRE";

  private IntegrationRequirement() {}

  /** Returns true when the system property, or else the environment variable, says true. */
  public static boolean required() {
    String value = System.getProperty(REQUIRE_PROPERTY);
    if (value == null || value.trim().isEmpty()) {
      value = System.getenv(REQUIRE_ENV);
    }
    return value != null && Boolean.parseBoolean(value.trim());
  }

  /** Skips or fails the calling test when its target is missing, naming what is missing. */
  public static void assumeOrFail(boolean available, String missing) {
    check(available, required(), missing);
  }

  static void check(boolean available, boolean required, String missing) {
    if (available) {
      return;
    }
    if (required) {
      throw new IllegalStateException(
          missing + ", and " + REQUIRE_PROPERTY + "=true forbids skipping the integration tier");
    }
    Assumptions.assumeTrue(false, "Skipping integration test: " + missing);
  }
}

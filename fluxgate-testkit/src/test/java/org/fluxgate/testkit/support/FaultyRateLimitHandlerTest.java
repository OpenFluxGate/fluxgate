package org.fluxgate.testkit.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.exception.FluxgateTimeoutException;
import org.fluxgate.core.handler.FluxgateRateLimitHandler;
import org.fluxgate.core.resilience.CircuitBreakerOpenException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("FaultyRateLimitHandler")
class FaultyRateLimitHandlerTest {

  private static final String RULE_SET = "api-limits";
  private static final RequestContext CALLER =
      RequestContext.builder().clientIp("10.0.0.1").build();

  private static InMemoryRateLimitHandler generous() {
    return InMemoryRateLimitHandler.withRuleSet(
        FluxgateTestRules.rule("per-ip")
            .perIp()
            .band(Duration.ofHours(1), 100)
            .toRuleSet(RULE_SET));
  }

  @Test
  @DisplayName("failing() throws the supplied exception on every call and counts the calls")
  void failingThrowsEveryTime() {
    FaultyRateLimitHandler handler =
        FaultyRateLimitHandler.failing(() -> new IllegalStateException("store down"));

    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> handler.tryConsume(CALLER, RULE_SET))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("store down");
    }
    assertThat(handler.callCount()).isEqualTo(3);
  }

  @Test
  @DisplayName("timingOut() and circuitOpen() throw the core resilience exceptions")
  void coreExceptions() {
    assertThatThrownBy(() -> FaultyRateLimitHandler.timingOut().tryConsume(CALLER, RULE_SET))
        .isInstanceOf(FluxgateTimeoutException.class);
    assertThatThrownBy(() -> FaultyRateLimitHandler.circuitOpen().tryConsume(CALLER, RULE_SET, 2))
        .isInstanceOf(CircuitBreakerOpenException.class);
  }

  @Test
  @DisplayName("failEvery(n) fails every nth call and delegates the rest")
  void failEveryNth() {
    FaultyRateLimitHandler handler = FaultyRateLimitHandler.failEvery(3, generous());

    List<String> outcomes = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      try {
        handler.tryConsume(CALLER, RULE_SET);
        outcomes.add("ok");
      } catch (FluxgateTimeoutException e) {
        outcomes.add("fail");
      }
    }

    assertThat(outcomes).containsExactly("ok", "ok", "fail", "ok", "ok", "fail");
  }

  @Test
  @DisplayName("failEvery(1) fails every call")
  void failEveryOne() {
    FaultyRateLimitHandler handler = FaultyRateLimitHandler.failEvery(1, generous());

    assertThatThrownBy(() -> handler.tryConsume(CALLER, RULE_SET))
        .isInstanceOf(FluxgateTimeoutException.class);
  }

  @Test
  @DisplayName("slow() waits before delegating, permits included")
  void slowDelegatesAfterTheDelay() {
    InMemoryRateLimitHandler delegate = generous();
    FluxgateRateLimitHandler handler = FaultyRateLimitHandler.slow(Duration.ofMillis(50), delegate);

    long start = System.nanoTime();
    RateLimitAssertions.assertAllowedWithRemaining(handler.tryConsume(CALLER, RULE_SET, 5), 95);
    long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;

    assertThat(elapsedMillis).isGreaterThanOrEqualTo(50L);
  }

  @Test
  @DisplayName("slow() turns an interrupt into a timeout and keeps the interrupt flag")
  void slowHonoursInterrupts() {
    FaultyRateLimitHandler handler = FaultyRateLimitHandler.slow(Duration.ofSeconds(5), generous());

    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> handler.tryConsume(CALLER, RULE_SET))
          .isInstanceOf(FluxgateTimeoutException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  @DisplayName("invalid arguments are refused")
  void invalidArguments() {
    assertThatThrownBy(() -> FaultyRateLimitHandler.failEvery(0, generous()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> FaultyRateLimitHandler.failEvery(2, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> FaultyRateLimitHandler.failing(null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> FaultyRateLimitHandler.slow(Duration.ofMillis(-1), generous()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> FaultyRateLimitHandler.slow(null, generous()))
        .isInstanceOf(NullPointerException.class);
  }
}

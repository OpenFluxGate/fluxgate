package org.fluxgate.testkit.support;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.exception.FluxgateTimeoutException;
import org.fluxgate.core.handler.FluxgateRateLimitHandler;
import org.fluxgate.core.handler.RateLimitResponse;
import org.fluxgate.core.resilience.CircuitBreakerOpenException;

/**
 * A rate limit handler that fails on purpose, to test what an application does when its rate limit
 * store is unavailable. The FluxGate filter, aspect and default exception mapping answer a failing
 * handler according to the failure behavior of the application, 503 by default. Wrap a real handler
 * to fail only some calls, or to slow every call down.
 */
public final class FaultyRateLimitHandler implements FluxgateRateLimitHandler {

  private final FluxgateRateLimitHandler delegate;
  private final Supplier<RuntimeException> failure;
  private final long failEvery;
  private final Duration delay;
  private final AtomicLong calls = new AtomicLong();

  private FaultyRateLimitHandler(
      FluxgateRateLimitHandler delegate,
      Supplier<RuntimeException> failure,
      long failEvery,
      Duration delay) {
    this.delegate = delegate;
    this.failure = failure;
    this.failEvery = failEvery;
    this.delay = delay;
  }

  /** Fails every call with the given exception. */
  public static FaultyRateLimitHandler failing(Supplier<RuntimeException> failure) {
    Objects.requireNonNull(failure, "failure must not be null");
    return new FaultyRateLimitHandler(null, failure, 1L, Duration.ZERO);
  }

  /** Fails every call with a FluxgateTimeoutException, as a store that stopped answering does. */
  public static FaultyRateLimitHandler timingOut() {
    return failing(() -> new FluxgateTimeoutException("tryConsume", Duration.ofMillis(100)));
  }

  /** Fails every call with a CircuitBreakerOpenException, as an open circuit breaker does. */
  public static FaultyRateLimitHandler circuitOpen() {
    return failing(() -> new CircuitBreakerOpenException("fluxgate-testkit"));
  }

  /**
   * Delegates to the given handler but fails every nth call with a FluxgateTimeoutException,
   * counting from the first call. One fails every call.
   */
  public static FaultyRateLimitHandler failEvery(long n, FluxgateRateLimitHandler delegate) {
    if (n < 1) {
      throw new IllegalArgumentException("n must be at least 1");
    }
    Objects.requireNonNull(delegate, "delegate must not be null");
    return new FaultyRateLimitHandler(
        delegate,
        () -> new FluxgateTimeoutException("tryConsume", Duration.ofMillis(100)),
        n,
        Duration.ZERO);
  }

  /** Delegates to the given handler after sleeping for the given delay on every call. */
  public static FaultyRateLimitHandler slow(Duration delay, FluxgateRateLimitHandler delegate) {
    Objects.requireNonNull(delay, "delay must not be null");
    Objects.requireNonNull(delegate, "delegate must not be null");
    if (delay.isNegative()) {
      throw new IllegalArgumentException("delay must not be negative");
    }
    return new FaultyRateLimitHandler(delegate, null, 0L, delay);
  }

  @Override
  public RateLimitResponse tryConsume(RequestContext context, String ruleSetId) {
    return tryConsume(context, ruleSetId, 1L);
  }

  @Override
  public RateLimitResponse tryConsume(RequestContext context, String ruleSetId, long permits) {
    long call = calls.incrementAndGet();
    if (!delay.isZero()) {
      try {
        Thread.sleep(delay.toMillis());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new FluxgateTimeoutException("tryConsume interrupted", e);
      }
    }
    if (failure != null && call % failEvery == 0) {
      throw failure.get();
    }
    return delegate.tryConsume(context, ruleSetId, permits);
  }

  /** Number of calls so far, failed ones included. */
  public long callCount() {
    return calls.get();
  }
}

package org.fluxgate.spring.reload;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.fluxgate.control.notify.RedisRuleChangeNotifier;
import org.fluxgate.core.config.LimitScope;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.config.RateLimitRule;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.key.LimitScopeKeyResolver;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.core.reload.RuleReloadEvent;
import org.fluxgate.redis.RedisRateLimiter;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.store.RedisTokenBucketStore;
import org.fluxgate.spring.reload.handler.RedisBucketResetHandler;
import org.fluxgate.spring.reload.strategy.RedisPubSubReloadStrategy;
import org.fluxgate.spring.support.RedisTestTarget;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A rule change travels from the control plane to the counters of a node, through a real Redis.
 *
 * <p>Uses the notifier of fluxgate-control-support, the Pub/Sub strategy and the reset handler
 * together, so it shows what a notification does to quotas that are in use: one for a rule set
 * resets that rule set, a full reload resets all of them. A control plane that sends a full reload
 * for the edit of one rule therefore hands every caller of every rule set a fresh quota.
 */
class RuleChangeNotificationIntegrationTest {

  private static final String SECRET = "a-shared-secret-for-this-test-only";

  private final String runId = UUID.randomUUID().toString().substring(0, 8);
  private final String channel = "fluxgate:test-reload:" + runId;
  private final BlockingQueue<RuleReloadEvent> handled = new LinkedBlockingQueue<>();

  private RedisRateLimiterConfig config;
  private RedisRateLimiter limiter;
  private RedisRuleChangeNotifier notifier;
  private RedisPubSubReloadStrategy strategy;

  @BeforeEach
  void startNode() throws IOException, InterruptedException {
    String uri = RedisTestTarget.uri();
    config = new RedisRateLimiterConfig(uri);
    limiter = new RedisRateLimiter(config.getTokenBucketStore());
    RedisTokenBucketStore ownBuckets =
        new RedisTokenBucketStore(
            RedisTestTarget.restrictedTo(config.getConnectionProvider(), "notify-" + runId));

    strategy =
        new RedisPubSubReloadStrategy(
            uri,
            channel,
            true,
            Duration.ofSeconds(1),
            Duration.ofSeconds(5),
            SECRET,
            Duration.ofMinutes(1));
    strategy.addListener(new RedisBucketResetHandler(ownBuckets), 1);
    strategy.addListener(handled::add, 2);
    strategy.start();

    notifier =
        new RedisRuleChangeNotifier(uri, channel, Duration.ofSeconds(5), "test-control", SECRET);
    waitUntilSubscribed();
  }

  /** The subscription is made in the background; the first message that is delivered proves it. */
  private void waitUntilSubscribed() throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (notifier.publishChange(ruleSetId("warm-up")) == 0) {
      assertThat(System.nanoTime()).as("subscribed within 10 s").isLessThan(deadline);
      TimeUnit.MILLISECONDS.sleep(20);
    }
    assertThat(handled.poll(5, TimeUnit.SECONDS)).isNotNull();
  }

  @AfterEach
  void stopNode() {
    if (strategy != null) {
      strategy.stop();
    }
    if (notifier != null) {
      notifier.close();
    }
    if (config != null) {
      RedisTestTarget.deleteKeys(config.getConnectionProvider(), runId);
      config.close();
    }
  }

  @Test
  @DisplayName("a change of one rule set resets the counters of that rule set only")
  void aChangeOfOneRuleSetResetsOnlyItsCounters() throws Exception {
    spendAllOf("login");
    spendAllOf("plan");

    notifier.notifyChange(ruleSetId("login"));

    RuleReloadEvent event = handled.poll(5, TimeUnit.SECONDS);
    assertThat(event).isNotNull();
    assertThat(event.getRuleSetId()).isEqualTo(ruleSetId("login"));
    assertThat(isAllowed("login")).as("login starts over").isTrue();
    assertThat(isAllowed("plan")).as("plan keeps its count").isFalse();
  }

  @Test
  @DisplayName("a full reload resets the counters of every rule set")
  void aFullReloadResetsTheCountersOfEveryRuleSet() throws Exception {
    spendAllOf("login");
    spendAllOf("plan");

    notifier.notifyFullReload();

    RuleReloadEvent event = handled.poll(5, TimeUnit.SECONDS);
    assertThat(event).isNotNull();
    assertThat(event.isFullReload()).isTrue();
    assertThat(isAllowed("login")).isTrue();
    assertThat(isAllowed("plan")).isTrue();
  }

  private void spendAllOf(String name) {
    assertThat(isAllowed(name)).isTrue();
    assertThat(isAllowed(name)).isFalse();
  }

  private boolean isAllowed(String name) {
    RateLimitRuleSet ruleSet =
        RateLimitRuleSet.builder(ruleSetId(name))
            .keyResolver(new LimitScopeKeyResolver())
            .rules(
                List.of(
                    RateLimitRule.builder("rule")
                        .name("rule")
                        .scope(LimitScope.PER_USER)
                        .addBand(RateLimitBand.builder(Duration.ofDays(1), 1).build())
                        .build()))
            .build();
    RequestContext caller = RequestContext.builder().userId("user-1").build();
    return limiter.tryConsume(caller, ruleSet, 1).isAllowed();
  }

  private String ruleSetId(String name) {
    return "notify-" + runId + "-" + name;
  }
}

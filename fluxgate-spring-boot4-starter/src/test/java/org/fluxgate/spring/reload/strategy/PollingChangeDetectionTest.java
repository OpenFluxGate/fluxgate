package org.fluxgate.spring.reload.strategy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.fluxgate.core.config.AccessControl;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.config.RateLimitRule;
import org.fluxgate.core.key.RateLimitKey;
import org.fluxgate.core.match.CidrSet;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.core.reload.CachingRuleSetProvider;
import org.fluxgate.core.reload.RuleReloadEvent;
import org.fluxgate.spring.reload.cache.CaffeineRuleCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Which edits of the store reach the rules a node serves when polling is the only reload strategy.
 *
 * <p>That is the default: without a Pub/Sub secret the starter polls. The node is wired like the
 * starter wires it - a caching provider that invalidates its entry on a reload event - and the
 * assertions are about the rule set it serves afterwards. The cache keeps an entry for five
 * minutes, so an edit that polling misses stays without effect for that long.
 */
class PollingChangeDetectionTest {

  private static final String ID = "orders";

  private final AtomicReference<RateLimitRuleSet> store = new AtomicReference<>();
  private final List<RuleReloadEvent> events = new ArrayList<>();
  private Runnable duringNextRead = () -> {};

  private PollingReloadStrategy strategy;
  private CachingRuleSetProvider node;

  @BeforeEach
  void startNode() {
    store.set(ruleSet(100, AccessControl.EMPTY));
    CaffeineRuleCache cache = new CaffeineRuleCache(Duration.ofMinutes(5), 100);
    node = new CachingRuleSetProvider(this::read, cache);
    strategy =
        new PollingReloadStrategy(
            node.getDelegate(), cache, Duration.ofHours(1), Duration.ofHours(1));
    strategy.addListener(node);
    strategy.addListener(events::add);
  }

  @Test
  @DisplayName("a new deny list entry is served after the next poll and resets no counter")
  void aNewDenyListEntryIsServedAfterTheNextPoll() {
    node.findById(ID);
    poll();

    store.set(ruleSet(100, denying("203.0.113.0/24")));
    poll();

    assertThat(served().getAccessControl().getDeniedIps().contains("203.0.113.9")).isTrue();
    assertThat(events).isEmpty();
  }

  @Test
  @DisplayName("an edit between the first request and the first poll is served")
  void anEditBeforeTheFirstPollIsServed() {
    node.findById(ID);

    store.set(ruleSet(5, AccessControl.EMPTY));
    poll();

    assertThat(served().getRules().get(0).getBands().get(0).getCapacity()).isEqualTo(5);
    assertThat(events).hasSize(1);
  }

  @Test
  @DisplayName("a rule set deleted before the first poll is no longer served")
  void aRuleSetDeletedBeforeTheFirstPollIsNoLongerServed() {
    node.findById(ID);

    store.set(null);
    poll();

    assertThat(node.findById(ID)).isEmpty();
    assertThat(events).hasSize(1);
  }

  @Test
  @DisplayName("a rule set that is created again starts without another event")
  void aRuleSetThatIsCreatedAgainStartsWithoutAnotherEvent() {
    node.findById(ID);
    poll();
    store.set(null);
    poll();
    assertThat(events).hasSize(1);

    store.set(ruleSet(5, AccessControl.EMPTY));
    node.findById(ID);
    poll();

    assertThat(events).hasSize(1);
  }

  @Test
  @DisplayName("polls without an edit raise no event, whatever else happened")
  void pollsWithoutAnEditRaiseNoEvent() {
    // Every event resets the counters of the rule set, so a false one hands out a fresh quota.
    store.set(ruleSet(100, denying("203.0.113.0/24")));
    node.findById(ID);
    RateLimitRuleSet cached = served();
    poll();
    store.set(ruleSet(100, denying("203.0.113.0/24"))); // equal content, other instances
    poll();
    strategy.markAllSeen(); // a full reload arrived through Pub/Sub
    poll();
    strategy.markSeen(ID); // a reload of this rule set arrived through Pub/Sub
    poll();

    assertThat(events).isEmpty();
    assertThat(served()).isSameAs(cached);
  }

  @Test
  @DisplayName("an edit that Pub/Sub reports during a poll raises no second event")
  void anEditThatPubSubReportsDuringAPollRaisesNoSecondEvent() {
    node.findById(ID);
    poll();
    store.set(ruleSet(5, AccessControl.EMPTY));
    duringNextRead = () -> strategy.markSeen(ID);
    poll();
    store.set(ruleSet(6, AccessControl.EMPTY));
    duringNextRead = strategy::markAllSeen;
    poll();

    assertThat(events).isEmpty();
  }

  @Test
  @DisplayName("an edit that a request loads while the first poll reads the store raises one event")
  void anEditLoadedDuringTheFirstPollRaisesOneEvent() {
    node.findById(ID);
    RateLimitRuleSet edited = ruleSet(5, AccessControl.EMPTY);
    // The store answers this poll with the old rules, and the cache holds the edited ones by then.
    duringNextRead = () -> node.getCache().put(ID, edited);
    poll();
    store.set(edited);
    poll();

    assertThat(events).hasSize(1);
  }

  private Optional<RateLimitRuleSet> read(String id) {
    Runnable action = duringNextRead;
    duringNextRead = () -> {};
    action.run();
    return Optional.ofNullable(store.get());
  }

  private void poll() {
    strategy.forceCheck(ID);
  }

  private RateLimitRuleSet served() {
    return node.findById(ID).orElseThrow(AssertionError::new);
  }

  private static AccessControl denying(String cidr) {
    return AccessControl.builder().deniedIps(CidrSet.of(List.of(cidr))).build();
  }

  private static RateLimitRuleSet ruleSet(long capacity, AccessControl accessControl) {
    return RateLimitRuleSet.builder(ID)
        .accessControl(accessControl)
        .rules(
            List.of(
                RateLimitRule.builder("rule")
                    .name("rule")
                    .addBand(RateLimitBand.builder(Duration.ofMinutes(1), capacity).build())
                    .build()))
        .keyResolver((context, rule) -> RateLimitKey.of("key"))
        .build();
  }
}

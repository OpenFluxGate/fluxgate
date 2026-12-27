package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.fluxgate.core.spi.RateLimitRuleSetProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.util.TestPropertyValues;

/**
 * A rule with a condition on a header that is not collected never applies, and its requests pass
 * without that limit. Say so at startup.
 */
class HeaderConditionWarningTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(FluxgateRateLimiterAutoConfiguration.class))
          .withPropertyValues(
              "fluxgate.ratelimit.mode=IN_MEMORY",
              "fluxgate.ratelimit.rule-sets[0].id=api",
              "fluxgate.ratelimit.rule-sets[0].rules[0].id=premium",
              "fluxgate.ratelimit.rule-sets[0].rules[0].bands[0].capacity=10",
              "fluxgate.ratelimit.rule-sets[0].rules[0].bands[0].window=1m");

  private final ApplicationContextRunner premiumTier =
      runner.withPropertyValues(
          "fluxgate.ratelimit.rule-sets[0].rules[0].matcher.header-equals.x-tier=premium");

  private Logger logger;
  private ListAppender<ILoggingEvent> appender;

  @BeforeEach
  void attach() {
    logger = (Logger) LoggerFactory.getLogger(FluxgateRateLimiterAutoConfiguration.class);
    appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
  }

  @AfterEach
  void detach() {
    logger.detachAppender(appender);
  }

  private List<String> warnings() {
    return appender.list.stream()
        .filter(e -> e.getLevel() == Level.WARN)
        .map(ILoggingEvent::getFormattedMessage)
        .filter(m -> m.contains("which FluxGate does not collect"))
        .collect(Collectors.toList());
  }

  private void assertWarnsAbout(String header) {
    assertThat(warnings()).hasSize(1);
    assertThat(warnings().get(0)).contains("[api/premium]").contains("[" + header + "]");
  }

  @Test
  void warnsWithTheDefaultSettings() {
    premiumTier.run(
        context -> {
          assertThat(context).hasNotFailed();
          assertWarnsAbout("x-tier");
        });
  }

  @Test
  void namesEveryRuleAndHeaderAndTheSettingsInOneWarning() {
    premiumTier
        .withPropertyValues(
            "fluxgate.ratelimit.rule-sets[0].rules[1].id=partner",
            "fluxgate.ratelimit.rule-sets[0].rules[1].matcher.header-present=X-Partner",
            "fluxgate.ratelimit.rule-sets[0].rules[1].bands[0].capacity=10",
            "fluxgate.ratelimit.rule-sets[0].rules[1].bands[0].window=1m",
            "fluxgate.ratelimit.rule-sets[1].id=admin",
            "fluxgate.ratelimit.rule-sets[1].rules[0].id=staff",
            "fluxgate.ratelimit.rule-sets[1].rules[0].matcher.header-present=X-Partner",
            "fluxgate.ratelimit.rule-sets[1].rules[0].bands[0].capacity=10",
            "fluxgate.ratelimit.rule-sets[1].rules[0].bands[0].window=1m")
        .run(
            context -> {
              assertThat(warnings()).hasSize(1);
              assertThat(warnings().get(0))
                  .contains("[api/premium, api/partner, admin/staff]")
                  .contains("[x-tier, X-Partner]")
                  .contains("set fluxgate.ratelimit.collect-headers=true and list the headers in");
            });
  }

  @Test
  void warnsWhenOnlyOneOfTheTwoSettingsIsThere() {
    premiumTier
        .withPropertyValues("fluxgate.ratelimit.header-allowlist=X-Tier")
        .run(context -> assertWarnsAbout("x-tier"));
    appender.list.clear();
    premiumTier
        .withPropertyValues("fluxgate.ratelimit.collect-headers=true")
        .run(context -> assertWarnsAbout("x-tier"));
  }

  @Test
  void staysQuietWhenTheHeaderIsCollected() {
    premiumTier
        .withPropertyValues(
            "fluxgate.ratelimit.collect-headers=true", "fluxgate.ratelimit.header-allowlist=X-Tier")
        .run(context -> assertThat(warnings()).isEmpty());
    runner
        .withPropertyValues(
            "fluxgate.ratelimit.rule-sets[0].rules[0].matcher.header-present=X-Tier",
            "fluxgate.ratelimit.collect-headers=true",
            "fluxgate.ratelimit.header-allowlist=x-tier")
        .run(context -> assertThat(warnings()).isEmpty());
  }

  @Test
  void staysQuietAboutARuleThatIsSwitchedOffOrHasNoHeaderCondition() {
    premiumTier
        .withPropertyValues("fluxgate.ratelimit.rule-sets[0].rules[0].enabled=false")
        .run(context -> assertThat(warnings()).isEmpty());
    runner
        .withPropertyValues("fluxgate.ratelimit.rule-sets[0].rules[0].matcher.path-patterns=/a/**")
        .run(context -> assertThat(warnings()).isEmpty());
  }

  @Test
  void staysQuietWhenLimitingIsSwitchedOff() {
    premiumTier
        .withPropertyValues("fluxgate.ratelimit.enabled=false")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(warnings()).isEmpty();
            });
  }

  /** A caller must not be able to send a header that only a customizer may add. */
  @Test
  void namesTheCustomizerBeforeTheAllowlist() {
    premiumTier.run(
        context ->
            assertThat(warnings().get(0))
                .contains("RequestContextCustomizer adds them, this is correct")
                .contains("must stay out of fluxgate.ratelimit.header-allowlist"));
  }

  /** Up to 0.5 such a rule applied, so an upgrade can remove a limit without this line. */
  @Test
  void warnsAboutACustomApiKeyHeaderHoweverItIsConfigured() {
    runner
        .withPropertyValues(
            "fluxgate.ratelimit.rule-sets[0].rules[0].matcher.header-present=X-Partner-Key",
            "fluxgate.ratelimit.identity.api-key-header=X-Partner-Key",
            "fluxgate.ratelimit.collect-headers=true",
            "fluxgate.ratelimit.header-allowlist=X-Partner-Key")
        .run(context -> assertWarnsAbout("X-Partner-Key"));
  }

  /** A properties file keeps a space at the end of a value. */
  @Test
  void warnsAboutACustomApiKeyHeaderWithASpaceAfterItsName() {
    runner
        .withPropertyValues(
            "fluxgate.ratelimit.rule-sets[0].rules[0].matcher.header-present=X-Partner-Key",
            "fluxgate.ratelimit.collect-headers=true",
            "fluxgate.ratelimit.header-allowlist=X-Partner-Key")
        .withInitializer(
            context ->
                TestPropertyValues.of(
                        Map.of("fluxgate.ratelimit.identity.api-key-header", "X-Partner-Key "))
                    .applyTo(context))
        .run(context -> assertWarnsAbout("X-Partner-Key"));
  }

  @Test
  void warnsWhenTheYamlRulesAreComposedWithAnotherSource() {
    premiumTier
        .withBean(
            YamlRuleSetComposer.DELEGATE_BEAN_NAME,
            RateLimitRuleSetProvider.class,
            () -> ruleSetId -> Optional.empty())
        .run(context -> assertWarnsAbout("x-tier"));
  }
}

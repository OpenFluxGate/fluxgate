package org.fluxgate.core.config;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.fluxgate.core.exception.InvalidRuleConfigException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link RateLimitRule}.
 *
 * <p>RateLimitRule is the core configuration object describing a rate limit rule. It is
 * intentionally storage-agnostic and engine-agnostic.
 */
@DisplayName("RateLimitRule Tests")
class RateLimitRuleTest {

  @Test
  void legacyTypedAttributeRetainsNullableAndCallerCastContract() {
    RateLimitRule rule =
        RateLimitRule.builder("legacy")
            .addBand(RateLimitBand.builder(Duration.ofSeconds(1), 5).build())
            .attributes(Map.of("tier", "gold"))
            .build();
    String tier = rule.getAttribute("tier", String.class);
    assertEquals("gold", tier);
    assertNull(rule.getAttribute("missing", String.class));
    assertEquals("gold", rule.getAttribute("tier", null));
    Object unchecked = rule.getAttribute("tier", Integer.class);
    assertEquals("gold", unchecked);
    assertThrows(
        ClassCastException.class,
        () -> {
          Integer typed = rule.getAttribute("tier", Integer.class);
          assertNotNull(typed);
        });
    assertEquals(Optional.empty(), rule.getOptionalAttribute("tier", Integer.class));
  }

  @Test
  void legacyTypedAttributeRetainsObjectReturnDescriptor() throws Exception {
    assertEquals(
        Object.class,
        RateLimitRule.class.getMethod("getAttribute", String.class, Class.class).getReturnType());
  }

  // Helper method to create a valid band
  private RateLimitBand createBand(Duration window, long capacity) {
    return RateLimitBand.builder(window, capacity).build();
  }

  // ==================== Basic Happy Path Tests ====================

  @Nested
  @DisplayName("Basic Happy Path Tests")
  class BasicHappyPathTests {

    @Test
    @DisplayName("should build rule with all custom fields")
    void build_shouldCreateRuleWithAllCustomFields() {
      // given
      String id = "rule-1";
      String name = "Custom Rule Name";
      boolean enabled = false;
      LimitScope scope = LimitScope.PER_IP;
      String keyStrategyId = "ip";
      OnLimitExceedPolicy policy = OnLimitExceedPolicy.WAIT_FOR_REFILL;
      String ruleSetId = "api-limits";
      RateLimitBand band1 = createBand(Duration.ofMinutes(1), 100);
      RateLimitBand band2 = createBand(Duration.ofHours(1), 1000);

      // when
      RateLimitRule rule =
          RateLimitRule.builder(id)
              .name(name)
              .enabled(enabled)
              .scope(scope)
              .keyStrategyId(keyStrategyId)
              .onLimitExceedPolicy(policy)
              .ruleSetId(ruleSetId)
              .addBand(band1)
              .addBand(band2)
              .build();

      // then
      assertEquals(id, rule.getId());
      assertEquals(name, rule.getName());
      assertFalse(rule.isEnabled());
      assertEquals(scope, rule.getScope());
      assertEquals(keyStrategyId, rule.getKeyStrategyId());
      assertEquals(policy, rule.getOnLimitExceedPolicy());
      assertEquals(ruleSetId, rule.getRuleSetIdOrNull());
      assertEquals(2, rule.getBands().size());
      assertEquals(band1.getCapacity(), rule.getBands().get(0).getCapacity());
      assertEquals(band2.getCapacity(), rule.getBands().get(1).getCapacity());
    }

    @Test
    @DisplayName("should preserve band order")
    void build_shouldPreserveBandOrder() {
      // given
      RateLimitBand band1 = createBand(Duration.ofSeconds(1), 10);
      RateLimitBand band2 = createBand(Duration.ofMinutes(1), 100);
      RateLimitBand band3 = createBand(Duration.ofHours(1), 1000);

      // when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(band1).addBand(band2).addBand(band3).build();

      // then
      List<RateLimitBand> bands = rule.getBands();
      assertEquals(3, bands.size());
      assertEquals(10, bands.get(0).getCapacity());
      assertEquals(100, bands.get(1).getCapacity());
      assertEquals(1000, bands.get(2).getCapacity());
    }

    @Test
    @DisplayName("toString should contain key fields")
    void toString_shouldContainKeyFields() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .name("Test Rule")
              .scope(LimitScope.PER_IP)
              .keyStrategyId("ip")
              .onLimitExceedPolicy(OnLimitExceedPolicy.REJECT_REQUEST)
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .build();

      // when
      String result = rule.toString();

      // then
      assertTrue(result.contains("id='rule-1'"));
      assertTrue(result.contains("name='Test Rule'"));
      assertTrue(result.contains("scope=PER_IP"));
      assertTrue(result.contains("keyStrategyId='ip'"));
      assertTrue(result.contains("onLimitExceedPolicy=REJECT_REQUEST"));
      assertTrue(result.contains("enabled=true"));
    }
  }

  // ==================== Default Behavior Tests ====================

  @Nested
  @DisplayName("Default Behavior Tests")
  class DefaultBehaviorTests {

    @Test
    @DisplayName("should use id as default name when name not provided")
    void build_shouldUseIdAsDefaultNameWhenNameNotProvided() {
      // given
      String id = "my-rule-id";

      // when
      RateLimitRule rule =
          RateLimitRule.builder(id).addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // then
      assertEquals(id, rule.getName());
    }

    @Test
    @DisplayName("should default enabled to true")
    void build_shouldDefaultEnabledToTrue() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // then
      assertTrue(rule.isEnabled());
    }

    @Test
    @DisplayName("should default scope to PER_API_KEY")
    void build_shouldDefaultScopeToPerApiKey() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // then
      assertEquals(LimitScope.PER_API_KEY, rule.getScope());
    }

    @Test
    @DisplayName("should default keyStrategyId to apiKey")
    void build_shouldDefaultKeyStrategyIdToApiKey() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // then
      assertEquals("apiKey", rule.getKeyStrategyId());
    }

    @Test
    @DisplayName("should default onLimitExceedPolicy to REJECT_REQUEST")
    void build_shouldDefaultOnLimitExceedPolicyToRejectRequest() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // then
      assertEquals(OnLimitExceedPolicy.REJECT_REQUEST, rule.getOnLimitExceedPolicy());
    }

    @Test
    @DisplayName("ruleSetId should be null when not set")
    void build_shouldAllowNullRuleSetId() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // then
      assertNull(rule.getRuleSetIdOrNull());
    }
  }

  // ==================== Bands Requirement Tests ====================

  @Nested
  @DisplayName("Bands Requirement Tests")
  class BandsRequirementTests {

    @Test
    @DisplayName("should throw IllegalArgumentException when no bands configured")
    void build_shouldThrowWhenNoBandsConfigured() {
      // given / when / then
      IllegalArgumentException exception =
          assertThrows(
              IllegalArgumentException.class, () -> RateLimitRule.builder("rule-1").build());
      assertTrue(exception.getMessage().contains("At least one RateLimitBand must be configured"));
      assertTrue(exception.getMessage().contains("rule-1"));
    }

    @Test
    @DisplayName("should allow single band")
    void build_shouldAllowSingleBand() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // then
      assertEquals(1, rule.getBands().size());
    }

    @Test
    @DisplayName("should allow multiple bands")
    void build_shouldAllowMultipleBands() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofSeconds(1), 10))
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .addBand(createBand(Duration.ofHours(1), 1000))
              .addBand(createBand(Duration.ofDays(1), 10000))
              .build();

      // then
      assertEquals(4, rule.getBands().size());
    }
  }

  // ==================== Null Safety Tests ====================

  @Nested
  @DisplayName("Null Safety Tests")
  class NullSafetyTests {

    @Test
    @DisplayName("builder(null) should throw NullPointerException")
    void builder_shouldThrowWhenIdIsNull() {
      // given / when / then
      NullPointerException exception =
          assertThrows(NullPointerException.class, () -> RateLimitRule.builder(null));
      assertTrue(exception.getMessage().contains("id must not be null"));
    }

    @Test
    @DisplayName("scope(null) should throw NullPointerException")
    void scope_shouldThrowWhenNull() {
      // given / when / then
      NullPointerException exception =
          assertThrows(
              NullPointerException.class,
              () ->
                  RateLimitRule.builder("rule-1")
                      .scope(null)
                      .addBand(createBand(Duration.ofMinutes(1), 100))
                      .build());
      assertTrue(exception.getMessage().contains("scope must not be null"));
    }

    @Test
    @DisplayName("keyStrategyId(null) should throw NullPointerException")
    void keyStrategyId_shouldThrowWhenNull() {
      // given / when / then
      NullPointerException exception =
          assertThrows(
              NullPointerException.class,
              () ->
                  RateLimitRule.builder("rule-1")
                      .keyStrategyId(null)
                      .addBand(createBand(Duration.ofMinutes(1), 100))
                      .build());
      assertTrue(exception.getMessage().contains("keyStrategyId must not be null"));
    }

    @Test
    @DisplayName("onLimitExceedPolicy(null) should throw NullPointerException")
    void onLimitExceedPolicy_shouldThrowWhenNull() {
      // given / when / then
      NullPointerException exception =
          assertThrows(
              NullPointerException.class,
              () ->
                  RateLimitRule.builder("rule-1")
                      .onLimitExceedPolicy(null)
                      .addBand(createBand(Duration.ofMinutes(1), 100))
                      .build());
      assertTrue(exception.getMessage().contains("onLimitExceedPolicy must not be null"));
    }

    @Test
    @DisplayName("addBand(null) should throw NullPointerException")
    void addBand_shouldThrowWhenNull() {
      // given / when / then
      NullPointerException exception =
          assertThrows(
              NullPointerException.class, () -> RateLimitRule.builder("rule-1").addBand(null));
      assertTrue(exception.getMessage().contains("band must not be null"));
    }
  }

  // ==================== Immutability Tests ====================

  @Nested
  @DisplayName("Immutability Tests")
  class ImmutabilityTests {

    @Test
    @DisplayName("getBands should return unmodifiable list")
    void getBands_shouldReturnUnmodifiableList() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // when
      List<RateLimitBand> bands = rule.getBands();

      // then
      assertThrows(
          UnsupportedOperationException.class,
          () -> bands.add(createBand(Duration.ofHours(1), 1000)));
    }

    @Test
    @DisplayName("getBands should not allow removal")
    void getBands_shouldNotAllowRemoval() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .addBand(createBand(Duration.ofHours(1), 1000))
              .build();

      // when
      List<RateLimitBand> bands = rule.getBands();

      // then
      assertThrows(UnsupportedOperationException.class, () -> bands.remove(0));
    }

    @Test
    @DisplayName("getBands should not allow clear")
    void getBands_shouldNotAllowClear() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // when
      List<RateLimitBand> bands = rule.getBands();

      // then
      assertThrows(UnsupportedOperationException.class, bands::clear);
    }
  }

  // ==================== Additional Edge Case Tests ====================

  @Nested
  @DisplayName("Edge Case Tests")
  class EdgeCaseTests {

    @Test
    @DisplayName("should allow explicit name override")
    void build_shouldAllowExplicitNameOverride() {
      // given
      String id = "rule-id";
      String customName = "Custom Name Different From ID";

      // when
      RateLimitRule rule =
          RateLimitRule.builder(id)
              .name(customName)
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .build();

      // then
      assertEquals(id, rule.getId());
      assertEquals(customName, rule.getName());
      assertNotEquals(rule.getId(), rule.getName());
    }

    @Test
    @DisplayName("should allow toggling enabled state")
    void build_shouldAllowTogglingEnabledState() {
      // given / when - disabled
      RateLimitRule disabledRule =
          RateLimitRule.builder("rule-1")
              .enabled(false)
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .build();

      // then
      assertFalse(disabledRule.isEnabled());

      // given / when - enabled
      RateLimitRule enabledRule =
          RateLimitRule.builder("rule-2")
              .enabled(true)
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .build();

      // then
      assertTrue(enabledRule.isEnabled());
    }

    @Test
    @DisplayName("should allow all LimitScope values")
    void build_shouldAllowAllLimitScopeValues() {
      // given / when / then
      for (LimitScope scope : LimitScope.values()) {
        RateLimitRule rule =
            RateLimitRule.builder("rule-" + scope.name())
                .scope(scope)
                .addBand(createBand(Duration.ofMinutes(1), 100))
                .build();
        assertEquals(scope, rule.getScope());
      }
    }

    @Test
    @DisplayName("should allow all OnLimitExceedPolicy values")
    void build_shouldAllowAllOnLimitExceedPolicyValues() {
      // given / when / then
      for (OnLimitExceedPolicy policy : OnLimitExceedPolicy.values()) {
        RateLimitRule rule =
            RateLimitRule.builder("rule-" + policy.name())
                .onLimitExceedPolicy(policy)
                .addBand(createBand(Duration.ofMinutes(1), 100))
                .build();
        assertEquals(policy, rule.getOnLimitExceedPolicy());
      }
    }
  }

  // ==================== Attributes Tests ====================

  @Nested
  @DisplayName("Attributes Tests")
  class AttributesTests {

    @Test
    @DisplayName("should have empty attributes by default")
    void build_shouldHaveEmptyAttributesByDefault() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1").addBand(createBand(Duration.ofMinutes(1), 100)).build();

      // then
      assertTrue(rule.getAttributes().isEmpty());
    }

    @Test
    @DisplayName("should set attributes using Map")
    void build_shouldSetAttributesUsingMap() {
      // given
      Map<String, Object> attrs = Map.of("tier", "premium", "priority", 1);

      // when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .attributes(attrs)
              .build();

      // then
      assertEquals(2, rule.getAttributes().size());
      assertEquals("premium", rule.getAttributes().get("tier"));
      assertEquals(1, rule.getAttributes().get("priority"));
    }

    @Test
    @DisplayName("should set single attribute")
    void build_shouldSetSingleAttribute() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .attribute("team", "billing")
              .build();

      // then
      assertEquals(1, rule.getAttributes().size());
      assertEquals("billing", rule.getAttributes().get("team"));
    }

    @Test
    @DisplayName("should set multiple attributes individually")
    void build_shouldSetMultipleAttributesIndividually() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .attribute("tier", "standard")
              .attribute("team", "api")
              .attribute("version", 2)
              .build();

      // then
      assertEquals(3, rule.getAttributes().size());
      assertEquals("standard", rule.getAttributes().get("tier"));
      assertEquals("api", rule.getAttributes().get("team"));
      assertEquals(2, rule.getAttributes().get("version"));
    }

    @Test
    @DisplayName("getAttribute should return value for existing key")
    void getAttribute_shouldReturnValueForExistingKey() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .attribute("tier", "premium")
              .build();

      // when / then
      assertEquals("premium", rule.getAttribute("tier"));
    }

    @Test
    @DisplayName("getAttribute should return null for non-existing key")
    void getAttribute_shouldReturnNullForNonExistingKey() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .attribute("tier", "premium")
              .build();

      // when / then
      assertNull(rule.getAttribute("nonExistent"));
    }

    @Test
    @DisplayName("getAttribute with type should return typed value")
    void getAttribute_withType_shouldReturnTypedValue() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .attribute("maxRetries", 5)
              .attribute("enabled", true)
              .attribute("ratio", 0.75)
              .build();

      // when / then — getAttribute now returns Optional<T>
      assertEquals(
          Optional.of(Integer.valueOf(5)), rule.getOptionalAttribute("maxRetries", Integer.class));
      assertEquals(Optional.of(Boolean.TRUE), rule.getOptionalAttribute("enabled", Boolean.class));
      assertEquals(
          Optional.of(Double.valueOf(0.75)), rule.getOptionalAttribute("ratio", Double.class));
    }

    @Test
    @DisplayName("getAttribute with type should return empty Optional for non-existing key")
    void getAttribute_withType_shouldReturnNullForNonExistingKey() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .attribute("tier", "premium")
              .build();

      // when / then — returns Optional.empty() rather than null
      assertEquals(Optional.empty(), rule.getOptionalAttribute("nonExistent", String.class));
    }

    @Test
    @DisplayName("getAttributes should return unmodifiable map")
    void getAttributes_shouldReturnUnmodifiableMap() {
      // given
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .attribute("tier", "premium")
              .build();

      // when
      Map<String, Object> attrs = rule.getAttributes();

      // then
      assertThrows(UnsupportedOperationException.class, () -> attrs.put("new", "value"));
    }
  }

  // ==================== Band Key Label Validation Tests ====================

  @Nested
  @DisplayName("Band Key Label Validation Tests")
  class BandKeyLabelValidationTests {

    @Test
    @DisplayName("should reject two bands sharing an explicit label")
    void build_shouldRejectDuplicateExplicitBandLabels() {
      // given
      RateLimitBand first = RateLimitBand.builder(Duration.ofMinutes(1), 100).label("api").build();
      RateLimitBand second = RateLimitBand.builder(Duration.ofHours(1), 1000).label("api").build();

      // when / then
      InvalidRuleConfigException exception =
          assertThrows(
              InvalidRuleConfigException.class,
              () -> RateLimitRule.builder("rule-1").addBand(first).addBand(second).build());
      assertTrue(exception.getMessage().contains("Duplicate band key label 'api'"));
      assertEquals("rule-1", exception.getRuleId());
    }

    @Test
    @DisplayName("should reject two unlabelled bands with the same window and capacity")
    void build_shouldRejectDuplicateDerivedBandLabels() {
      // given - both bands derive the key label "100-per-60s"
      RateLimitBand first = createBand(Duration.ofMinutes(1), 100);
      RateLimitBand second = createBand(Duration.ofMinutes(1), 100);

      // when / then
      assertThrows(
          InvalidRuleConfigException.class,
          () -> RateLimitRule.builder("rule-1").addBand(first).addBand(second).build());
    }

    @Test
    @DisplayName("should accept unlabelled bands with distinct windows")
    void build_shouldAcceptDistinctDerivedBandLabels() {
      // given / when
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMinutes(1), 100))
              .addBand(createBand(Duration.ofHours(1), 1000))
              .build();

      // then
      assertEquals(2, rule.getBands().size());
    }

    @Test
    @DisplayName("should accept two unlabelled sub-second bands of the same capacity")
    void build_shouldAcceptDistinctSubSecondBands() {
      // given - both derived the label "10-per-0s" while the window was truncated to seconds
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofMillis(500), 10))
              .addBand(createBand(Duration.ofMillis(200), 10))
              .build();

      // then
      assertEquals(2, rule.getBands().size());
      assertEquals("10-per-500ms", rule.getBands().get(0).getKeyLabel());
      assertEquals("10-per-200ms", rule.getBands().get(1).getKeyLabel());
    }

    @Test
    @DisplayName("should accept a whole-second band next to a fractional-second one")
    void build_shouldAcceptWholeAndFractionalSecondBands() {
      // given - both derived the label "10-per-1s"
      RateLimitRule rule =
          RateLimitRule.builder("rule-1")
              .addBand(createBand(Duration.ofSeconds(1), 10))
              .addBand(createBand(Duration.ofMillis(1500), 10))
              .build();

      // then
      assertEquals(2, rule.getBands().size());
      assertEquals("10-per-1s", rule.getBands().get(0).getKeyLabel());
      assertEquals("10-per-1500ms", rule.getBands().get(1).getKeyLabel());
    }
  }

  // ==================== Equality Tests ====================

  @Nested
  @DisplayName("Equality Tests")
  class EqualityTests {

    private RateLimitRule buildRule(String id) {
      return RateLimitRule.builder(id)
          .name("Test Rule")
          .scope(LimitScope.PER_IP)
          .keyStrategyId("ip")
          .onLimitExceedPolicy(OnLimitExceedPolicy.REJECT_REQUEST)
          .ruleSetId("api-limits")
          .attribute("tier", "premium")
          .addBand(RateLimitBand.builder(Duration.ofMinutes(1), 100).label("per-minute").build())
          .addBand(RateLimitBand.builder(Duration.ofHours(1), 1000).label("per-hour").build())
          .build();
    }

    @Test
    @DisplayName("independently built identical rules should be equal with the same hashCode")
    void equals_shouldBeValueBased() {
      // given - two instances built separately, as a storage adapter would on every load
      RateLimitRule first = buildRule("rule-1");
      RateLimitRule second = buildRule("rule-1");

      // then - reload strategies hash rule lists to detect changes; identity hashing broke that
      assertEquals(first, second);
      assertEquals(first.hashCode(), second.hashCode());
      assertEquals(List.of(first).hashCode(), List.of(second).hashCode());
    }

    @Test
    @DisplayName("rules differing in any field should not be equal")
    void equals_shouldDistinguishDifferentFields() {
      // given
      RateLimitRule rule = buildRule("rule-1");

      // when / then
      assertNotEquals(rule, buildRule("rule-2"));
      assertNotEquals(
          rule,
          RateLimitRule.builder("rule-1")
              .name("Test Rule")
              .scope(LimitScope.PER_USER)
              .keyStrategyId("ip")
              .onLimitExceedPolicy(OnLimitExceedPolicy.REJECT_REQUEST)
              .ruleSetId("api-limits")
              .attribute("tier", "premium")
              .addBand(
                  RateLimitBand.builder(Duration.ofMinutes(1), 100).label("per-minute").build())
              .addBand(RateLimitBand.builder(Duration.ofHours(1), 1000).label("per-hour").build())
              .build());
    }

    @Test
    @DisplayName("rules differing only in a band should not be equal")
    void equals_shouldDistinguishDifferentBands() {
      // given
      RateLimitRule rule = buildRule("rule-1");
      RateLimitRule changed =
          RateLimitRule.builder("rule-1")
              .name("Test Rule")
              .scope(LimitScope.PER_IP)
              .keyStrategyId("ip")
              .onLimitExceedPolicy(OnLimitExceedPolicy.REJECT_REQUEST)
              .ruleSetId("api-limits")
              .attribute("tier", "premium")
              .addBand(
                  RateLimitBand.builder(Duration.ofMinutes(1), 200).label("per-minute").build())
              .addBand(RateLimitBand.builder(Duration.ofHours(1), 1000).label("per-hour").build())
              .build();

      // when / then
      assertNotEquals(rule, changed);
    }

    @Test
    @DisplayName("equals should return false for null and other types")
    void equals_shouldReturnFalseForNullAndOtherTypes() {
      // given
      RateLimitRule rule = buildRule("rule-1");

      // when / then
      assertNotEquals(null, rule);
      assertNotEquals(rule, "not-a-rule");
    }
  }
}

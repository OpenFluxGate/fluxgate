package org.fluxgate.integration.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;

class IntegrationRequirementTest {

  private String saved;

  @AfterEach
  void restoreProperty() {
    if (saved == null) {
      System.clearProperty(IntegrationRequirement.REQUIRE_PROPERTY);
    } else {
      System.setProperty(IntegrationRequirement.REQUIRE_PROPERTY, saved);
    }
  }

  @Test
  void aReachableTargetNeitherSkipsNorFails() {
    assertThatCode(() -> IntegrationRequirement.check(true, true, "no Redis"))
        .doesNotThrowAnyException();
  }

  @Test
  void aMissingTargetSkipsByDefault() {
    assertThatThrownBy(() -> IntegrationRequirement.check(false, false, "no Redis"))
        .isInstanceOf(TestAbortedException.class)
        .hasMessageContaining("no Redis");
  }

  @Test
  void aMissingTargetFailsWhenTheTierIsRequired() {
    assertThatThrownBy(() -> IntegrationRequirement.check(false, true, "no Redis"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no Redis")
        .hasMessageContaining("fluxgate.it.require=true");
  }

  @Test
  void theSystemPropertyTurnsTheRequirementOn() {
    saved = System.getProperty(IntegrationRequirement.REQUIRE_PROPERTY);

    System.setProperty(IntegrationRequirement.REQUIRE_PROPERTY, "true");
    assertThat(IntegrationRequirement.required()).isTrue();

    System.setProperty(IntegrationRequirement.REQUIRE_PROPERTY, "false");
    assertThat(IntegrationRequirement.required()).isFalse();
  }
}

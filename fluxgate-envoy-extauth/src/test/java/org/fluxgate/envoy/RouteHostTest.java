package org.fluxgate.envoy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RouteHostTest {

  /** The adapter removes the port of a request, so that a host with a port never matches. */
  @ParameterizedTest
  @ValueSource(strings = {"api.test:8443", "[::1]:8443", "::1"})
  void refusesAHostThatNoRequestCanMatch(String host) {
    assertThatThrownBy(() -> route(host)).isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"api.test", "API.test", "[::1]", "10.0.0.1"})
  void acceptsAHostWithoutAPort(String host) {
    assertThat(route(host).hosts()).containsExactly(host);
  }

  private static EnvoyProperties.Route route(String host) {
    return new EnvoyProperties.Route("a", "/api", List.of(), List.of(host), "rules", 1);
  }
}

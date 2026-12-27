package org.fluxgate.envoy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.fluxgate.core.config.RuleMatcher;
import org.fluxgate.core.match.SimpleAntPathMatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

/** A client can write a path in many ways, and the application reads all of them as one. */
class EnvoyRequestAdapterPathTest {

  private static EnvoyRequestAdapter adapter(List<String> headers) {
    return new EnvoyRequestAdapter(
        new EnvoyProperties(
            "test-only-secret",
            false,
            List.of(),
            "X-Forwarded-For",
            List.of(),
            headers,
            List.of(
                new EnvoyProperties.Route("login", "/api/login", List.of(), List.of(), "strict", 1),
                new EnvoyProperties.Route("rest", "/", List.of(), List.of(), "wide", 1)),
            List.of()),
        List.of());
  }

  private static MockHttpServletRequest request(String path) {
    var request = new MockHttpServletRequest("GET", "/authz" + path);
    request.addHeader("Host", "shop.example");
    request.addHeader("X-FluxGate-Authz-Secret", "test-only-secret");
    return request;
  }

  @ParameterizedTest
  @CsvSource({
    "/api/login, /api/login, strict",
    "/api/login/, /api/login, strict",
    "/%61pi/login, /api/login, strict",
    "/api/%6cogin, /api/login, strict",
    "/api/%6Cogin/, /api/login, strict",
    "/api/items%3Abatch, /api/items:batch, wide",
    "/api/users/%40me, /api/users/@me, wide",
    "/api/%EC%A3%BC%EB%AC%B8, /api/주문, wide",
    "/api/%ec%a3%bc%eb%ac%b8, /api/주문, wide",
    "/api/my%20file, /api/my file, wide"
  })
  void routesAndRulesSeeThePathOfTheApplication(String written, String read, String ruleSet) {
    var adapted = adapter(List.of()).adapt(request(written)).orElseThrow();

    assertThat(adapted.route().ruleSetId()).isEqualTo(ruleSet);
    assertThat(adapted.context().getEndpoint()).isEqualTo(read);
    var rule = RuleMatcher.builder().addPathPattern(read).build();
    assertThat(rule.matches(adapted.context(), SimpleAntPathMatcher.INSTANCE)).isTrue();
    // A pattern in the written form worked before and goes on to work.
    var old = RuleMatcher.builder().addPathPattern(written).build();
    assertThat(old.matches(adapted.context(), SimpleAntPathMatcher.INSTANCE)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/files", "/files/", "/files/*", "/%66iles/"})
  void aPatternCanEndWithASlash(String pattern) {
    var adapted = adapter(List.of()).adapt(request("/%66iles/")).orElseThrow();
    var rule = RuleMatcher.builder().addPathPattern(pattern).build();

    assertThat(rule.matches(adapted.context(), SimpleAntPathMatcher.INSTANCE)).isTrue();
  }

  @Test
  void aRouteInTheWrittenFormStillMatches() {
    String prefix = "/api/%EC%A3%BC%EB%AC%B8";
    var adapter =
        new EnvoyRequestAdapter(
            new EnvoyProperties(
                "test-only-secret",
                false,
                List.of(),
                "X-Forwarded-For",
                List.of(),
                List.of(),
                List.of(
                    new EnvoyProperties.Route("orders", prefix, List.of(), List.of(), "own", 1)),
                List.of()),
            List.of());

    assertThat(adapter.adapt(request(prefix + "/7")).orElseThrow().route().id())
        .isEqualTo("orders");
  }

  @Test
  void malformedEscapesAreRefused() {
    assertThatThrownBy(() -> adapter(List.of()).adapt(request("/api/%zz")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theSecretNeverReachesTheContextHoweverItsNameIsWritten() {
    var adapted =
        adapter(List.of(" X-FluxGate-Authz-Secret ", "Host"))
            .adapt(request("/api/x"))
            .orElseThrow();

    assertThat(adapted.context().getHeaders()).containsOnlyKeys("host");
  }
}

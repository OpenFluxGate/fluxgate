package org.fluxgate.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.match.SimpleAntPathMatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("RuleMatcher Tests")
class RuleMatcherTest {

  private static final SimpleAntPathMatcher PATH_MATCHER = SimpleAntPathMatcher.INSTANCE;

  private static RequestContext ctx(String method, String path) {
    return RequestContext.builder().method(method).endpoint(path).build();
  }

  private static RequestContext ctxWithHeader(
      String method, String path, String hName, String hVal) {
    return RequestContext.builder().method(method).endpoint(path).header(hName, hVal).build();
  }

  // ===== matchAll =====

  @Test
  @DisplayName("matchAll() accepts any request")
  void matchAll_acceptsEverything() {
    RuleMatcher m = RuleMatcher.matchAll();
    assertThat(m.matches(ctx("GET", "/anything/at/all"), PATH_MATCHER)).isTrue();
    assertThat(m.matches(ctx("DELETE", "/admin/delete"), PATH_MATCHER)).isTrue();
  }

  // ===== methods =====

  @Nested
  @DisplayName("Method matching")
  class MethodTests {

    @Test
    @DisplayName("method filter accepts listed method")
    void methodMatchesListed() {
      Set<String> methods = Collections.singleton("GET");
      RuleMatcher m = RuleMatcher.builder().methods(methods).build();
      assertThat(m.matches(ctx("GET", "/api"), PATH_MATCHER)).isTrue();
    }

    @Test
    @DisplayName("method filter rejects unlisted method")
    void methodRejectsUnlisted() {
      Set<String> methods = Collections.singleton("GET");
      RuleMatcher m = RuleMatcher.builder().methods(methods).build();
      assertThat(m.matches(ctx("POST", "/api"), PATH_MATCHER)).isFalse();
    }

    @Test
    @DisplayName(
        "method comparison is case-insensitive on input (builder normalises to upper-case)")
    void methodInputCaseInsensitive() {
      Set<String> methods = Collections.singleton("get"); // lower-case input
      RuleMatcher m = RuleMatcher.builder().methods(methods).build();
      assertThat(m.matches(ctx("GET", "/api"), PATH_MATCHER)).isTrue();
    }
  }

  // ===== path patterns =====

  @Nested
  @DisplayName("Path matching")
  class PathTests {

    @Test
    @DisplayName("include pattern matches /api/ prefix")
    void includePattern() {
      RuleMatcher m = RuleMatcher.builder().addPathPattern("/api/**").build();
      assertThat(m.matches(ctx("GET", "/api/users/1"), PATH_MATCHER)).isTrue();
      assertThat(m.matches(ctx("GET", "/admin/users"), PATH_MATCHER)).isFalse();
    }

    @Test
    @DisplayName("exclude beats include")
    void excludeBeatsInclude() {
      RuleMatcher m =
          RuleMatcher.builder()
              .addPathPattern("/api/**")
              .addExcludePathPattern("/api/health")
              .build();
      assertThat(m.matches(ctx("GET", "/api/users"), PATH_MATCHER)).isTrue();
      assertThat(m.matches(ctx("GET", "/api/health"), PATH_MATCHER)).isFalse();
    }

    @Test
    @DisplayName("no patterns means any path accepted")
    void noPatternsAcceptsAll() {
      RuleMatcher m = RuleMatcher.builder().build();
      assertThat(m.matches(ctx("GET", "/anything"), PATH_MATCHER)).isTrue();
    }

    @Test
    @DisplayName("an include pattern may match any way to read the path")
    void includePatternMatchesAnAlternativeEndpoint() {
      RequestContext request = ctxWithAlternative("/token", "/api/../token");

      assertThat(matcher("/token").matches(request, PATH_MATCHER)).isTrue();
      assertThat(matcher("/api/*/token").matches(request, PATH_MATCHER)).isTrue();
      assertThat(matcher("/other").matches(request, PATH_MATCHER)).isFalse();
    }

    @Test
    @DisplayName("an exclude pattern has to match every way to read the path")
    void excludePatternHasToMatchEveryAlternativeEndpoint() {
      RuleMatcher m = RuleMatcher.builder().addExcludePathPattern("/public/**").build();

      assertThat(m.matches(ctxWithAlternative("/token", "/public/../token"), PATH_MATCHER))
          .isTrue();
      assertThat(m.matches(ctxWithAlternative("/public/a", "/x/../public/a"), PATH_MATCHER))
          .isTrue();
      assertThat(m.matches(ctxWithAlternative("/public/a/b", "/public/a%2Fb"), PATH_MATCHER))
          .isFalse();
    }

    @Test
    @DisplayName("the include and the exclude patterns judge the same way to read the path")
    void includeAndExcludeJudgeTheSameEndpoint() {
      RuleMatcher m =
          RuleMatcher.builder()
              .addPathPattern("/api/**")
              .addExcludePathPattern("/api/*/token")
              .build();

      // The first path is not included and the second one is excluded.
      assertThat(m.matches(ctxWithAlternative("/token", "/api/../token"), PATH_MATCHER)).isFalse();
    }

    @Test
    @DisplayName("a slash at the end of an alternative counts for an include pattern only")
    void slashAtTheEndOfAnAlternativeCountsForAnIncludePatternOnly() {
      RequestContext request = ctxWithAlternative("/files", "/files/");
      RuleMatcher withoutFiles =
          RuleMatcher.builder().addPathPattern("/**").addExcludePathPattern("/files").build();

      assertThat(matcher("/files").matches(request, PATH_MATCHER)).isTrue();
      assertThat(matcher("/files/").matches(request, PATH_MATCHER)).isTrue();
      assertThat(matcher("/files/*").matches(request, PATH_MATCHER)).isTrue();
      assertThat(withoutFiles.matches(request, PATH_MATCHER)).isFalse();
      assertThat(withoutFiles.matches(ctxWithAlternative("/a", "/b/"), PATH_MATCHER)).isTrue();
    }

    private RuleMatcher matcher(String includePattern) {
      return RuleMatcher.builder().addPathPattern(includePattern).build();
    }

    private RequestContext ctxWithAlternative(String path, String alternative) {
      return RequestContext.builder()
          .method("GET")
          .endpoint(path)
          .alternativeEndpoint(alternative)
          .build();
    }
  }

  // ===== header matching =====

  @Nested
  @DisplayName("Header matching")
  class HeaderTests {

    @Test
    @DisplayName("headerEquals matches exact value")
    void headerEqualsExact() {
      RuleMatcher m = RuleMatcher.builder().headerEquals("x-tier", "premium").build();
      RequestContext yes = ctxWithHeader("GET", "/api", "x-tier", "premium");
      RequestContext no = ctxWithHeader("GET", "/api", "x-tier", "free");
      assertThat(m.matches(yes, PATH_MATCHER)).isTrue();
      assertThat(m.matches(no, PATH_MATCHER)).isFalse();
    }

    @Test
    @DisplayName("headerEquals name is case-insensitive (builder lower-cases it)")
    void headerNameCaseInsensitive() {
      RuleMatcher m = RuleMatcher.builder().headerEquals("X-Tier", "premium").build();
      // context header stored with lower-case name
      RequestContext yes = ctxWithHeader("GET", "/api", "x-tier", "premium");
      assertThat(m.matches(yes, PATH_MATCHER)).isTrue();
    }

    @Test
    @DisplayName("headerPresent requires the header to be present")
    void headerPresent() {
      RuleMatcher m = RuleMatcher.builder().headerPresent("x-api-version").build();
      RequestContext yes = ctxWithHeader("GET", "/api", "x-api-version", "2");
      RequestContext no = ctx("GET", "/api");
      assertThat(m.matches(yes, PATH_MATCHER)).isTrue();
      assertThat(m.matches(no, PATH_MATCHER)).isFalse();
    }
  }

  // ===== combined =====

  @Test
  @DisplayName("all constraints are ANDed")
  void allConstraintsAnded() {
    RuleMatcher m =
        RuleMatcher.builder()
            .methods(Collections.singleton("POST"))
            .addPathPattern("/api/**")
            .headerPresent("authorization")
            .build();

    RequestContext ok =
        RequestContext.builder()
            .method("POST")
            .endpoint("/api/orders")
            .header("authorization", "Bearer token")
            .build();
    RequestContext wrongMethod =
        RequestContext.builder()
            .method("GET")
            .endpoint("/api/orders")
            .header("authorization", "Bearer token")
            .build();
    RequestContext missingHeader =
        RequestContext.builder().method("POST").endpoint("/api/orders").build();

    assertThat(m.matches(ok, PATH_MATCHER)).isTrue();
    assertThat(m.matches(wrongMethod, PATH_MATCHER)).isFalse();
    assertThat(m.matches(missingHeader, PATH_MATCHER)).isFalse();
  }

  // ===== case-insensitivity and locale independence =====

  @Nested
  @DisplayName("Header name case and default locale")
  class CaseAndLocaleTests {

    @Test
    @DisplayName("header conditions match regardless of the request header name's case")
    void headerNameCaseInsensitive() {
      RuleMatcher m =
          RuleMatcher.builder().headerEquals("X-Tier", "premium").headerPresent("X-Api").build();
      RequestContext mixed =
          RequestContext.builder().header("X-Tier", "premium").header("X-API", "1").build();
      RequestContext upper =
          RequestContext.builder().header("X-TIER", "premium").header("x-api", "1").build();

      assertThat(m.matches(mixed, PATH_MATCHER)).isTrue();
      assertThat(m.matches(upper, PATH_MATCHER)).isTrue();
    }

    @Test
    @DisplayName("method and header normalisation ignores a Turkish default locale")
    void turkishDefaultLocale() {
      Locale previous = Locale.getDefault();
      Locale.setDefault(new Locale("tr", "TR"));
      try {
        RuleMatcher m =
            RuleMatcher.builder()
                .methods(Set.of("options"))
                .headerEquals("X-TIER", "premium")
                .headerPresent("X-ID")
                .build();
        RequestContext context =
            RequestContext.builder()
                .method("options")
                .header("x-tier", "premium")
                .header("x-id", "1")
                .build();

        assertThat(m.getMethods()).containsExactly("OPTIONS");
        assertThat(m.getHeaderEquals()).containsKey("x-tier");
        assertThat(m.matches(context, PATH_MATCHER)).isTrue();
      } finally {
        Locale.setDefault(previous);
      }
    }
  }
}

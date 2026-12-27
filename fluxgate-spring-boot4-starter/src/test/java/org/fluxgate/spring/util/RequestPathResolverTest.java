package org.fluxgate.spring.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.WebUtils;

/** Unit tests for {@link RequestPathResolver}. */
class RequestPathResolverTest {

  @Test
  void shouldReturnThePathAsIsWhenAlreadyNormalized() {
    assertThat(resolve("/api/users", "")).isEqualTo("/api/users");
  }

  @Test
  void shouldStripMatrixParameters() {
    // /api/login;jsessionid=1 reaches the same handler as /api/login and must match its pattern.
    assertThat(resolve("/api/login;jsessionid=ABC123", "")).isEqualTo("/api/login");
  }

  @Test
  void shouldDecodeEncodedSlashes() {
    assertThat(resolve("/api%2Flogin", "")).isEqualTo("/api/login");
  }

  @Test
  void shouldCollapseRepeatedSlashes() {
    assertThat(resolve("//api//login", "")).isEqualTo("/api/login");
  }

  @Test
  void shouldDropATrailingSlashButKeepTheRoot() {
    assertThat(resolve("/api/login/", "")).isEqualTo("/api/login");
    assertThat(resolve("/", "")).isEqualTo("/");
  }

  @Test
  void shouldRemoveTheContextPath() {
    assertThat(resolve("/app/api/users", "/app")).isEqualTo("/api/users");
  }

  @ParameterizedTest
  @CsvSource({
    "/shop;x/api/login, /shop;x",
    "/shop;jsessionid=1/api/login, /shop;jsessionid=1",
    "/x/../shop/api/login, /x/../shop",
    "/x//../shop/api/login, /x//../shop",
    "/.//shop/api/login, /.//shop",
    "/x;y/../shop/api/login, /x;y/../shop",
    "/x%3By/../shop/api/login, /x%3By/../shop",
    "/shop/%2e%2e//shop/api/login, /shop/%2e%2e//shop",
    "/%73hop/api/login, /%73hop",
    "//shop/api/login, /shop"
  })
  void shouldRemoveAContextPathThatIsReportedAsTheClientWroteIt(String uri, String contextPath) {
    // Tomcat reports these context paths for an application at one and the same place.
    assertThat(resolve(uri, contextPath)).isEqualTo("/api/login");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/shop;x/api/login",
        "/x/../shop/api/login",
        "/shop/../shop/api/login",
        "/x//../shop/api;y/./login/"
      })
  void shouldRemoveAContextPathThatIsReportedInItsPlainForm(String uri) {
    // Jetty and Undertow report the plain form, whatever the client wrote.
    assertThat(resolve(uri, "/shop")).isEqualTo("/api/login");
  }

  @Test
  void shouldRemoveAContextPathOfSeveralSegments() {
    assertThat(resolve("/a//b;x/api/login", "/a//b;x")).isEqualTo("/api/login");
    assertThat(resolve("/a/b", "/a/b")).isEqualTo("/");
    assertThat(resolve("/a/b/", "/a/b")).isEqualTo("/");
  }

  @Test
  void shouldKeepAContextPathThatIsOnlyTheStartOfASegment() {
    assertThat(resolve("/shop/shop/api", "/shop")).isEqualTo("/shop/api");
    assertThat(resolve("/shopping/api", "")).isEqualTo("/shopping/api");
  }

  @ParameterizedTest
  @CsvSource({"/api/login, /shop", "/shopping/api, /shop", "/shop/../api/login, /shop"})
  void shouldReportAPathOutsideItsContextPathAsUnresolvable(String uri, String contextPath) {
    // Every include pattern would miss the full path, which switches the limit off silently.
    assertThat(resolve(uri, contextPath)).isEqualTo(RequestPathResolver.UNRESOLVABLE_PATH);
  }

  @Test
  void shouldReportARequestAboveTheRootAsUnresolvable() {
    assertThat(resolve("/../api/login", "")).isEqualTo(RequestPathResolver.UNRESOLVABLE_PATH);
    assertThat(resolve("/api/../../login", "")).isEqualTo(RequestPathResolver.UNRESOLVABLE_PATH);
    assertThat(resolve("/..hidden/file", "")).isEqualTo("/..hidden/file");
  }

  @Test
  void shouldRemoveAContextPathAboveTheRoot() {
    // A caller can send such a context path when the proxy passes its header for the prefix on.
    assertThat(resolve("/../api/login", "/..")).isEqualTo("/api/login");
    assertThat(resolve("/..;x/p/api/login", "/..;x/p")).isEqualTo("/api/login");
    assertThat(resolve("/../../api/login", "/..")).isEqualTo(RequestPathResolver.UNRESOLVABLE_PATH);
  }

  @Test
  void shouldResolveThePathOfAnInclude() {
    MockHttpServletRequest request = request("/a/outer", "/a");
    request.setAttribute(WebUtils.INCLUDE_REQUEST_URI_ATTRIBUTE, "/b/api/login");
    request.setAttribute(WebUtils.INCLUDE_CONTEXT_PATH_ATTRIBUTE, "/b");
    assertThat(RequestPathResolver.resolve(request)).isEqualTo("/api/login");
  }

  @ParameterizedTest
  @ValueSource(strings = {"IBM037", "UTF-16", "!"})
  void shouldNotLetTheClientChooseTheCharsetOfThePath(String charset) {
    // The client names the charset of the body.
    MockHttpServletRequest request = request("/%61pi/login", "");
    request.setCharacterEncoding(charset);
    assertThat(RequestPathResolver.resolve(request)).isEqualTo("/api/login");
  }

  @ParameterizedTest
  @CsvSource({
    "/api/users, '', /api/users",
    "/, '', /",
    "/shop/, /shop, /",
    "/;jsessionid=1, '', /",
    "//api//users, '', /api/users",
    "/api/login;jsessionid=1, '', /api/login",
    "/api/v1;x=1/token, '', /api/v1/token",
    // The session id has another name when the session cookie has one.
    "/;SHOPSESSION=1A.node1, '', /",
    "/js/app.js;SHOPSESSION=1A, '', /js/app.js",
    "/api/.well-known/v1.2, '', /api/.well-known/v1.2",
    "/api/a%20b%3Fc, '', /api/a b?c",
    "/shop/api/users, /shop, /api/users",
    "/shop, /shop, /",
    "/%EC%83%81%ED%92%88/1, '', /\uC0C1\uD488/1"
  })
  void shouldReadAnOrdinaryPathInOneWay(String uri, String contextPath, String path) {
    MockHttpServletRequest request = request(uri, contextPath);
    // The filter of Spring Boot sets this encoding.
    request.setCharacterEncoding("UTF-8");
    assertThat(RequestPathResolver.resolveAll(request)).containsExactly(path);
  }

  @ParameterizedTest
  @CsvSource({
    // Spring MVC matches the segments as the client wrote them.
    "/api/../token, '', /token, /api/../token",
    "/./start, '', /start, /./start",
    "/api/..;x/token, '', /token, /api/../token",
    "/api/%2e%2e/token, '', /token, /api/../token",
    "/files/a%2Fb, '', /files/a/b, '/files/a\\b'",
    "/files/a%5Cb, '', /files/a/b, '/files/a\\b'",
    "/shop/../shop/x/./y, /shop/../shop, /x/y, /x/./y",
    // With an AntPathMatcher it does not find such a context path in the path.
    "/shop;x/start, /shop;x, /start, /shop/start",
    "/../start, '', /__fluxgate_unresolvable__, /../start",
    // A mapping can end with a slash, or with a star that matches nothing.
    "/files/, '', /files, /files/",
    "/files//, '', /files, /files/",
    "/files/;jsessionid=1, '', /files, /files/",
    "/files/;SHOPSESSION=1A, '', /files, /files/",
    "/shop/files/, /shop, /files, /files/",
    // With matrix variables switched on, parameters can be a segment of the path.
    "/api/;x=1/token, '', /api/token, /api/;x=1/token",
    "/api/v1;%2Ftoken, '', /api/v1, /api/v1;/token",
    "/api/v1;x=1;y=%2ftoken, '', /api/v1, /api/v1;x=1;y=/token"
  })
  void shouldReadAnUnusualPathInTheWaysOfSpringMvc(
      String uri, String contextPath, String path, String otherPath) {
    assertThat(RequestPathResolver.resolveAll(request(uri, contextPath)))
        .containsExactly(path, otherPath);
  }

  @Test
  void shouldReadThePathOfAViewWithItsSlash() {
    // The mapping of a view controller is compared with the path without its parameters.
    assertThat(RequestPathResolver.resolveAll(request("/shop;x/view/;y", "/shop;x")))
        .contains("/view", "/view/");
  }

  @ParameterizedTest
  @CsvSource({
    // Jetty takes the empty segment for the parent and finds another path than the resolver.
    "/api//../login, /api/login, , /api/login",
    "/api/;/../login, /api/login, , /api/login",
    "/x/../app/api/;/../login, /app, /api/login, /app/api/login",
    // With matrix variables switched on, Spring MVC takes the path behind that of the servlet.
    "/x;%2Fapi%2Flogin, /x, , /api/login",
    "/app;x=1/api/;x=1/token, /app, /api/token, /app/api/;x=1/token"
  })
  void shouldAlsoReadThePathThatTheContainerHasFound(
      String uri, String servletPath, String pathInfo, String path) {
    MockHttpServletRequest request = request(uri, "");
    request.setServletPath(servletPath);
    request.setPathInfo(pathInfo);
    assertThat(RequestPathResolver.resolve(request)).isNotEqualTo(path);
    assertThat(RequestPathResolver.resolveAll(request)).contains(path);
  }

  @Test
  void shouldKeepThePathOfTheApplicationNextToThatOfTheContainer() {
    // The older path matcher of Spring MVC ends a segment at an encoded slash.
    MockHttpServletRequest request = request("/api/../a%2Fb", "");
    request.setServletPath("/a/b");
    assertThat(RequestPathResolver.resolveAll(request))
        .containsExactly("/a/b", "/api/../a\\b", "/api/../a/b");
  }

  @ParameterizedTest
  @CsvSource({
    "/a/api/../token, /token, /api/../token",
    "/a/api/;x=1/token, /api/token, /api/;x=1/token"
  })
  void shouldReadThePathOfAnIncludeInTheWaysOfSpringMvc(String uri, String path, String otherPath) {
    MockHttpServletRequest request = request("/a/outer", "/a");
    request.setAttribute(WebUtils.INCLUDE_REQUEST_URI_ATTRIBUTE, uri);
    request.setAttribute(WebUtils.INCLUDE_CONTEXT_PATH_ATTRIBUTE, "/a");
    assertThat(RequestPathResolver.resolveAll(request)).containsExactly(path, otherPath);
  }

  @Test
  void shouldKeepTheResolvedPathWhenThereIsNoOtherWayToReadIt() {
    assertThat(RequestPathResolver.resolveAll(null)).containsExactly("/");
    assertThat(RequestPathResolver.resolveAll(request("/login%zz", "")))
        .containsExactly(RequestPathResolver.UNRESOLVABLE_PATH);
  }

  @Test
  void shouldTreatAMissingContextPathAsTheRoot() {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getRequestURI()).thenReturn("/api/login");
    assertThat(RequestPathResolver.resolve(request)).isEqualTo("/api/login");
  }

  @Test
  void shouldCollapseSlashesThatComeFromBackslashes() {
    assertThat(resolve("/api%5c/login", "")).isEqualTo("/api/login");
  }

  @Test
  void shouldFallBackToTheRootWhenThereIsNoUri() {
    assertThat(RequestPathResolver.resolve(null)).isEqualTo("/");
  }

  @Test
  void shouldNormalizeStandaloneValues() {
    assertThat(RequestPathResolver.normalize(null)).isEqualTo("/");
    assertThat(RequestPathResolver.normalize("")).isEqualTo("/");
    assertThat(RequestPathResolver.normalize("api/users")).isEqualTo("/api/users");
  }

  @Test
  void shouldRemoveEncodedParentSegments() {
    // N-1: the container decodes and normalizes before routing, so /api/%2e%2e/login reaches the
    // /login handler. Seeing /api/../login here missed the include pattern /login and matched the
    // exclude pattern /actuator/**, so the rate limiter was bypassed either way.
    assertThat(resolve("/api/%2e%2e/login", "")).isEqualTo("/login");
    assertThat(resolve("/api/..%2flogin", "")).isEqualTo("/login");
    assertThat(resolve("/actuator/%2e%2e/login", "")).isEqualTo("/login");
  }

  @Test
  void shouldRemoveCurrentDirectorySegments() {
    assertThat(resolve("/api/./login", "")).isEqualTo("/api/login");
    assertThat(resolve("/api/%2e/login", "")).isEqualTo("/api/login");
  }

  @Test
  void shouldRemoveParentSegmentsAfterTheContextPathIsStripped() {
    assertThat(resolve("/app/api/%2e%2e/login", "/app")).isEqualTo("/login");
  }

  @Test
  void shouldFoldPathsEscapingTheRootToTheRoot() {
    // Such a path has no normal form, so fail closed: the root is rate limited like any other path.
    assertThat(RequestPathResolver.normalize("/../login")).isEqualTo("/");
    assertThat(RequestPathResolver.normalize("/../../etc/passwd")).isEqualTo("/");
  }

  @Test
  void shouldReportAnUndecodablePathAsUnresolvable() {
    // N-2: falling back to the raw URI prepended the context path, missed every include pattern
    // and switched rate limiting off silently.
    assertThat(resolve("/login%zz", "")).isEqualTo(RequestPathResolver.UNRESOLVABLE_PATH);
  }

  @Test
  void shouldWarnOnceAboutUndecodablePathsAndSuppressRepeatsWithinTheInterval() {
    Logger logger = (Logger) LoggerFactory.getLogger(RequestPathResolver.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      RequestPathResolver.resetUnresolvablePathWarnings();

      for (int i = 0; i < 3; i++) {
        assertThat(resolve("/login%zz", "")).isEqualTo(RequestPathResolver.UNRESOLVABLE_PATH);
      }

      assertThat(appender.list.stream().filter(e -> e.getLevel() == Level.WARN))
          .as("the first undecodable path warns, the repeats within the interval do not")
          .hasSize(1);
    } finally {
      logger.detachAppender(appender);
    }
  }

  @Test
  void shouldKeepOrdinaryPathsUntouched() {
    assertThat(resolve("/api/login.json", "")).isEqualTo("/api/login.json");
    assertThat(resolve("/api/v1.2/users", "")).isEqualTo("/api/v1.2/users");
    assertThat(resolve("/api/.well-known/jwks", "")).isEqualTo("/api/.well-known/jwks");
  }

  private static String resolve(String uri, String contextPath) {
    return RequestPathResolver.resolve(request(uri, contextPath));
  }

  private static MockHttpServletRequest request(String uri, String contextPath) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
    request.setRequestURI(uri);
    request.setContextPath(contextPath);
    return request;
  }
}

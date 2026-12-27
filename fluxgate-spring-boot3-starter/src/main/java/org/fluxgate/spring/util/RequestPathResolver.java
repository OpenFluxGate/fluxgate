package org.fluxgate.spring.util;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.fluxgate.core.util.LogThrottle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UrlPathHelper;
import org.springframework.web.util.WebUtils;

/**
 * Resolves the path that include/exclude patterns are matched against.
 *
 * <p>{@code request.getRequestURI()} is the raw, still encoded request line and must never be
 * matched directly: {@code /api/login;jsessionid=1}, {@code /api%2Flogin}, {@code //api/login} and
 * {@code /api/login/} all reach the same Spring MVC handler as {@code /api/login} but none of them
 * match the pattern {@code /api/login}. A context path also makes every {@code /api/**} pattern
 * miss silently. This resolver removes those discrepancies:
 *
 * <ul>
 *   <li>matrix parameters ({@code ;jsessionid=...}) are stripped
 *   <li>the path is URL decoded, so an encoded slash becomes a real segment separator
 *   <li>the servlet context path is removed, so patterns do not depend on it. It is normalized like
 *       the rest of the path first, because a container may report it as the client wrote it
 *   <li>repeated slashes are collapsed and a trailing slash is dropped (except for the root)
 *   <li>{@code .} and {@code ..} segments are removed, so {@code /api/%2e%2e/login} is matched as
 *       the {@code /login} the container routes it to
 * </ul>
 *
 * <p>Normalization is deliberately fail closed. A path that cannot be decoded at all, or that ends
 * up outside the context path or above the root, resolves to {@link #UNRESOLVABLE_PATH}, which the
 * filter treats as included and never excluded. Silently skipping the rate limiter for a request
 * nobody can normalize is the worse outcome.
 *
 * <p>Container mapping and library normalization can never be made identical in principle. {@link
 * #resolveAll} therefore adds the paths that Spring MVC may see, and a reverse proxy should still
 * reject requests containing {@code %2e}, {@code %2f} or {@code %5c}.
 */
public final class RequestPathResolver {

  private static final Logger log = LoggerFactory.getLogger(RequestPathResolver.class);

  /**
   * Path substituted for a request whose URI cannot be resolved.
   *
   * <p>It is not a legal request target, so it matches no operator pattern by accident, and the
   * filter special cases it to "rate limit this".
   */
  public static final String UNRESOLVABLE_PATH = "/__fluxgate_unresolvable__";

  /** Minimum gap between two warnings about unresolvable paths. */
  private static final Duration WARN_INTERVAL = Duration.ofMinutes(1);

  private static final UrlPathHelper PATH_HELPER = createPathHelper();

  /** Reads a path like Spring MVC in an application that has switched on matrix variables. */
  private static final UrlPathHelper MATRIX_PATH_HELPER = createMatrixPathHelper();

  /**
   * Parameters that such an application takes for a segment of the path. They stand alone between
   * two slashes, the first of which can be encoded, or hold an encoded slash.
   */
  private static final Pattern PARAMETERS_AS_SEGMENT =
      Pattern.compile("(?:/|%2[fF]);[^/]*/|;[^/;]*%2[fF]");

  /**
   * Throttle of the unresolvable path warning.
   *
   * <p>Anyone can send a malformed escape sequence, so the warning is rate limited to one per
   * {@link #WARN_INTERVAL} and the per-request detail goes to DEBUG. A log line per request would
   * otherwise be a denial of service against the log pipeline.
   */
  private static volatile LogThrottle unresolvablePathWarnings = new LogThrottle(WARN_INTERVAL);

  /** Restarts the warning throttle so a test sees the first warning; tests only. */
  static void resetUnresolvablePathWarnings() {
    unresolvablePathWarnings = new LogThrottle(WARN_INTERVAL);
  }

  private RequestPathResolver() {
    // Utility class
  }

  /**
   * Resolves the normalized, context-path independent lookup path for a request.
   *
   * @param request the HTTP request
   * @return the normalized path, never null and always starting with {@code /}
   */
  public static String resolve(HttpServletRequest request) {
    if (request == null || request.getRequestURI() == null) {
      return "/";
    }
    try {
      return requireBelowRoot(
          removeContextPath(
              removeDotSegments(PATH_HELPER.getRequestUri(request)),
              removeDotSegments(contextPathOf(request))));
    } catch (RuntimeException e) {
      // N-2: an undecodable path cannot be normalized. Falling back to the raw URI would prepend
      // the context path, miss every include pattern and switch rate limiting off silently, so
      // report a path that is treated as "limit this" instead.
      warnAboutUnresolvablePath(e);
      return UNRESOLVABLE_PATH;
    }
  }

  /**
   * Returns every way to read the path of a request, the {@link #resolve resolved} path first.
   *
   * <p>Spring MVC looks for a controller with the path as the client wrote it. For {@code
   * /api/../token} it can call a controller of {@code /api/{version}/token}, while the resolved
   * path is {@code /token}. So a limit has to apply when its patterns match one of these paths.
   *
   * <p>A path with a slash at the end counts as two, without the slash and with it. Only the second
   * one matches the patterns {@code /files/} and {@code /files/*}, like the mappings of a
   * controller.
   *
   * <p>Parameters count when an application that has switched on matrix variables takes them for a
   * segment, as in {@code /api/;x/token}. The session id at the end of a link never does.
   *
   * @param request the HTTP request
   * @return the paths without duplicates, a single one for an ordinary request
   */
  public static List<String> resolveAll(HttpServletRequest request) {
    Set<String> paths = new LinkedHashSet<>();
    paths.add(resolve(request));
    if (request != null && request.getRequestURI() != null) {
      addPath(paths, () -> readByPathPatterns(request));
      addPath(paths, () -> UrlPathHelper.defaultInstance.getPathWithinApplication(request));
      addPath(paths, () -> readByServletPath(request, UrlPathHelper.defaultInstance));
      if (PARAMETERS_AS_SEGMENT.matcher(uriOf(request)).find()) {
        addPath(paths, () -> MATRIX_PATH_HELPER.getPathWithinApplication(request));
        addPath(paths, () -> readByServletPath(request, MATRIX_PATH_HELPER));
      }
    }
    return List.copyOf(paths);
  }

  private static void addPath(Set<String> paths, Supplier<String> reader) {
    try {
      String path = reader.get();
      String cleaned = cleanSlashes(path);
      paths.add(cleaned);
      if (path.endsWith("/") && cleaned.length() > 1) {
        paths.add(cleaned + "/");
      }
    } catch (RuntimeException e) {
      // Spring MVC reads the path with the same code, so it finds no controller either.
      log.debug("Spring MVC cannot read the request path", e);
    }
  }

  /**
   * Reads the path like the path patterns of Spring MVC, which are its default. They keep dot
   * segments, and for them an encoded slash does not end a segment.
   */
  private static String readByPathPatterns(HttpServletRequest request) {
    StringBuilder path = new StringBuilder();
    // An encoded slash is one character of its segment, and a question mark has to match it.
    for (PathContainer.Element element :
        RequestPath.parse(uriOf(request), request.getContextPath())
            .pathWithinApplication()
            .elements()) {
      path.append(
          element instanceof PathContainer.PathSegment
              ? ((PathContainer.PathSegment) element).valueToMatch().replace('/', '\\')
              : element.value());
    }
    return path.toString();
  }

  private static String uriOf(HttpServletRequest request) {
    Object included = request.getAttribute(WebUtils.INCLUDE_REQUEST_URI_ATTRIBUTE);
    return included != null ? included.toString() : request.getRequestURI();
  }

  /**
   * Reads the path that the container has found, which Spring MVC uses in some older setups. An
   * example is {@code EnableWebMvc} on Spring Boot 2.7 with Jetty.
   */
  private static String readByServletPath(HttpServletRequest request, UrlPathHelper helper) {
    String path = helper.getLookupPathForRequest(request);
    return request.getPathInfo() == null ? path : request.getServletPath() + path;
  }

  /**
   * Returns the context path of a request, cleaned the way the helper cleans the whole path.
   *
   * <p>Tomcat reports it as the client wrote it, with parameters, parent segments and escapes.
   */
  private static String contextPathOf(HttpServletRequest request) {
    Object included = request.getAttribute(WebUtils.INCLUDE_CONTEXT_PATH_ATTRIBUTE);
    String contextPath = included != null ? included.toString() : request.getContextPath();
    // Minimal or mocked requests may report a null context path, which stands for the root.
    return contextPath == null
        ? ""
        : PATH_HELPER.decodeRequestString(request, PATH_HELPER.removeSemicolonContent(contextPath));
  }

  /** Removes a normalized context path from the start of a normalized path. */
  private static String removeContextPath(String path, String contextPath) {
    if (contextPath.equals("/")) {
      return path;
    }
    if (path.equals(contextPath)) {
      return "/";
    }
    if (path.startsWith(contextPath + "/")) {
      return path.substring(contextPath.length());
    }
    // The container found the application under a path that does not name it here. Every pattern
    // would miss such a path, so the caller fails closed.
    throw new IllegalArgumentException("path outside the context path");
  }

  private static String requireBelowRoot(String path) {
    if (path.equals("/..") || path.startsWith("/../")) {
      throw new IllegalArgumentException("path above the root");
    }
    return path;
  }

  /**
   * Normalizes an already decoded path: collapses repeated slashes, removes dot segments and drops
   * a trailing slash.
   *
   * @param path the path to normalize, may be null
   * @return the normalized path, never null and always starting with {@code /}
   */
  public static String normalize(String path) {
    String normalized = removeDotSegments(path);
    // Parent segments that escape the root stay at the front. Such a path has no normal form, so
    // fold it to the root. The path of a request is reported as unresolvable instead.
    return normalized.startsWith("/..") ? "/" : normalized;
  }

  private static String removeDotSegments(String path) {
    if (path == null || path.isEmpty()) {
      return "/";
    }
    // Backslashes become slashes first, because the clean up below does the same too late.
    String normalized = cleanSlashes(path.replace('\\', '/'));
    // N-1: remove "." and ".." segments. Without this, /api/%2e%2e/login is seen here as
    // /api/../login while the container routes it to /login, so it misses the include pattern
    // /login and matches the exclude pattern /actuator/** - a rate limit bypass either way.
    return cleanSlashes(StringUtils.cleanPath(normalized));
  }

  /** Collapses repeated slashes, adds a missing leading slash and drops a trailing one. */
  private static String cleanSlashes(String path) {
    String cleaned = path.indexOf("//") >= 0 ? path.replaceAll("/{2,}", "/") : path;
    if (!cleaned.startsWith("/")) {
      cleaned = "/" + cleaned;
    }
    return cleaned.length() > 1 && cleaned.endsWith("/")
        ? cleaned.substring(0, cleaned.length() - 1)
        : cleaned;
  }

  /** Warns at most once per interval; the per-request detail stays at DEBUG. */
  private static void warnAboutUnresolvablePath(RuntimeException cause) {
    log.debug("Unresolvable request path, rate limiting it as an unmatched path", cause);
    if (unresolvablePathWarnings.tryAcquire()) {
      log.warn(
          "Request path could not be resolved ({}); such requests are rate limited as unmatched"
              + " paths. Enable DEBUG on {} for per-request detail.",
          cause.getClass().getSimpleName(),
          RequestPathResolver.class.getName());
    }
  }

  private static UrlPathHelper createPathHelper() {
    UrlPathHelper helper =
        new UrlPathHelper() {
          @Override
          protected String determineEncoding(HttpServletRequest request) {
            // The client names the charset of the body, not that of the path.
            return "UTF-8";
          }
        };
    helper.setUrlDecode(true);
    helper.setRemoveSemicolonContent(true);
    return helper;
  }

  private static UrlPathHelper createMatrixPathHelper() {
    UrlPathHelper helper = new UrlPathHelper();
    helper.setRemoveSemicolonContent(false);
    return helper;
  }
}

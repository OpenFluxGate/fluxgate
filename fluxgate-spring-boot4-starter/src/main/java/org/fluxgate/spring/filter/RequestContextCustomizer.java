package org.fluxgate.spring.filter;

import jakarta.servlet.http.HttpServletRequest;
import org.fluxgate.core.context.RequestContext;

/**
 * Interface for customizing how RequestContext is built from HTTP requests.
 *
 * <p>Implement this interface to customize:
 *
 * <ul>
 *   <li>User identification (e.g., from JWT tokens)
 *   <li>Custom attributes (e.g., tenant ID, region)
 *   <li>Any other RequestContext fields
 * </ul>
 *
 * <p>A customizer runs last and wins over everything the filter has checked. Do not copy a request
 * header that a caller can set into the client IP, the user or an attribute that a rule counts by,
 * or the caller gets a new bucket with every value it sends. Behind a proxy, set the client IP with
 * the properties for it, which check the sender first.
 *
 * <p>An example for an application in which a filter has already verified the tenant of the user.
 *
 * <pre>
 * public class TenantCustomizer implements RequestContextCustomizer {
 *
 *     public RequestContext.Builder customize(RequestContext.Builder builder,
 *                                              HttpServletRequest request) {
 *         Object tenant = request.getAttribute("verifiedTenantId");
 *         if (tenant instanceof String) {
 *             builder.attribute("tenantId", tenant);
 *         }
 *         return builder;
 *     }
 * }
 * </pre>
 *
 * @see FluxgateRateLimitFilter
 */
@FunctionalInterface
public interface RequestContextCustomizer {

  /**
   * Customize the RequestContext builder before the context is built.
   *
   * <p>The builder is already populated with default values extracted from the request. You can
   * override any values or add custom attributes.
   *
   * @param builder The pre-populated RequestContext builder
   * @param request The HTTP request
   * @return The customized builder (usually the same instance)
   */
  RequestContext.Builder customize(RequestContext.Builder builder, HttpServletRequest request);

  /**
   * Default no-op customizer that returns the builder unchanged.
   *
   * @return A customizer that does nothing
   */
  static RequestContextCustomizer identity() {
    return (builder, request) -> builder;
  }

  /**
   * Combines this customizer with another, applying this one first.
   *
   * @param after The customizer to apply after this one
   * @return A combined customizer
   */
  default RequestContextCustomizer andThen(RequestContextCustomizer after) {
    return (builder, request) -> after.customize(this.customize(builder, request), request);
  }
}

package org.fluxgate.sample.standalone.java11.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.handler.FluxgateRateLimitHandler;
import org.fluxgate.core.handler.RateLimitResponse;
import org.fluxgate.spring.filter.FluxgateRateLimitFilter;
import org.fluxgate.spring.filter.IdentitySource;
import org.fluxgate.spring.filter.RequestContextFactory;
import org.fluxgate.spring.properties.FluxgateProperties;
import org.fluxgate.spring.properties.FluxgateProperties.FailureBehavior;
import org.fluxgate.spring.properties.FluxgateProperties.RateLimitProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The filters of the sample follow the settings that its README tells the reader to change. */
class MultipleFiltersConfigTest {

  private final FluxgateProperties properties = new FluxgateProperties();

  @Test
  void theUserIdHeaderCountsOnlyWhenTheIdentitySourceAsksForIt() throws Exception {
    assertThat(compositeKey()).isEqualTo("127.0.0.1");

    properties.getRatelimit().getIdentity().setSource(IdentitySource.HEADERS);

    assertThat(compositeKey()).isEqualTo("127.0.0.1:user-A");
  }

  @Test
  void theForwardingHeaderCountsOnlyWhenItsProxyIsTrusted() throws Exception {
    properties.getRatelimit().setTrustedProxies(Collections.singletonList("127.0.0.1"));
    assertThat(compositeKey()).isEqualTo("127.0.0.1");

    properties.getRatelimit().setTrustClientIpHeader(true);

    assertThat(compositeKey()).isEqualTo("203.0.113.9");
  }

  @Test
  void theForwardingHeaderOfAnUnknownProxyIsIgnored() throws Exception {
    properties.getRatelimit().setTrustClientIpHeader(true);
    properties.getRatelimit().setTrustedProxies(Collections.singletonList("10.0.0.1"));

    assertThat(compositeKey()).isEqualTo("127.0.0.1");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/test/composite", "/api/test/multi-filter", "/api/test"})
  void everyFilterFollowsTheHeaderSettings(String path) throws Exception {
    RateLimitProperties rateLimit = properties.getRatelimit();
    rateLimit.setTrustClientIpHeader(true);
    rateLimit.setClientIpHeader("X-Real-IP");
    rateLimit.setCollectHeaders(true);
    rateLimit.setHeaderAllowlist(Collections.singletonList("X-Plan"));
    rateLimit.getIdentity().setSource(IdentitySource.HEADERS);
    rateLimit.getIdentity().setUserIdHeader("X-Member");
    rateLimit.getIdentity().setApiKeyHeader("X-Partner-Key");
    MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
    request.addHeader("X-Real-IP", "203.0.113.7");
    request.addHeader("X-Plan", "gold");
    request.addHeader("X-Member", "member-1");
    request.addHeader("X-Partner-Key", "partner-1");

    RequestContext context = contextOf(request);

    assertThat(context.getClientIp()).isEqualTo("203.0.113.7");
    assertThat(context.getHeaders()).containsEntry("X-Plan", "gold");
    assertThat(context.getUserId()).isEqualTo("member-1");
    assertThat(context.getApiKey()).isEqualTo("partner-1");
  }

  @ParameterizedTest
  @ValueSource(strings = {"/api/test/composite", "/api/test/multi-filter", "/api/test"})
  void everyFilterFollowsTheFailureBehavior(String path) throws Exception {
    FluxgateRateLimitHandler failing =
        (context, ruleSetId) -> {
          throw new IllegalStateException("The rule store does not answer");
        };
    assertThat(send(new MockHttpServletRequest("GET", path), failing).getStatus()).isEqualTo(503);

    properties.getRatelimit().setFailureBehavior(FailureBehavior.ALLOW);

    assertThat(send(new MockHttpServletRequest("GET", path), failing).getStatus()).isEqualTo(200);
  }

  @Test
  void theFiltersGoAwayWhenRateLimitingIsSwitchedOff() {
    WebApplicationContextRunner sample =
        new WebApplicationContextRunner()
            .withUserConfiguration(MultipleFiltersConfig.class)
            .withBean(FluxgateProperties.class)
            .withBean(FluxgateRateLimitHandler.class, () -> FluxgateRateLimitHandler.ALLOW_ALL);

    sample.run(
        context -> assertThat(context.getBeansOfType(FilterRegistrationBean.class)).hasSize(3));
    sample
        .withPropertyValues("fluxgate.ratelimit.enabled=false")
        .run(context -> assertThat(context).doesNotHaveBean(FilterRegistrationBean.class));
  }

  private Object compositeKey() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test/composite");
    request.addHeader("X-User-Id", "user-A");
    request.addHeader("X-Forwarded-For", "203.0.113.9");
    return contextOf(request).getAttribute("ipUser");
  }

  private RequestContext contextOf(MockHttpServletRequest request) throws Exception {
    AtomicReference<RequestContext> seen = new AtomicReference<>();
    send(
        request,
        (context, ruleSetId) -> {
          seen.set(context);
          return RateLimitResponse.allowed(9, 0);
        });
    return seen.get();
  }

  /** Sends the request through all three filters. Its path decides which one limits it. */
  private MockHttpServletResponse send(
      MockHttpServletRequest request, FluxgateRateLimitHandler handler) throws Exception {
    MultipleFiltersConfig config = new MultipleFiltersConfig();
    RequestContextFactory contextFactory =
        config.sampleRequestContextFactory(properties, config.requestContextCustomizer());
    MockHttpServletResponse response = new MockHttpServletResponse();

    for (FilterRegistrationBean<FluxgateRateLimitFilter> registration :
        Arrays.asList(
            config.compositeKeyApiFilter(handler, contextFactory, properties),
            config.multiFilterApiFilter(handler, contextFactory, properties),
            config.apiFilter(handler, contextFactory, properties))) {
      registration.getFilter().doFilter(request, response, new MockFilterChain());
    }
    return response;
  }
}

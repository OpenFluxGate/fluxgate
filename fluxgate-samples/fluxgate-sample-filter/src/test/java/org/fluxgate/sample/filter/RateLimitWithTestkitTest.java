package org.fluxgate.sample.filter;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.Duration;
import java.util.function.Function;
import org.fluxgate.core.handler.FluxgateRateLimitHandler;
import org.fluxgate.spring.annotation.EnableFluxgateFilter;
import org.fluxgate.spring.filter.FluxgateRateLimitFilter;
import org.fluxgate.testkit.support.FaultyRateLimitHandler;
import org.fluxgate.testkit.support.FluxgateTestRules;
import org.fluxgate.testkit.support.InMemoryRateLimitHandler;
import org.fluxgate.testkit.support.RateLimitHeaderAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/**
 * Shows how an application tests its rate limits with the FluxGate testkit instead of Redis. The in
 * memory handler applies real rules behind the real filter, and the header assertions read the
 * answer the client would see. The faulty handler stands in for a rate limit store that is down.
 */
class RateLimitWithTestkitTest {

  @RestController
  static class Hello {

    @GetMapping("/api/hello")
    String hello() {
      return "hello";
    }
  }

  @Configuration(proxyBeanMethods = false)
  @EnableWebMvc
  @EnableFluxgateFilter(ruleSetId = "api-limits", includePatterns = "/api/*")
  static class Web {

    @Bean
    Hello hello() {
      return new Hello();
    }
  }

  private static WebApplicationContextRunner app(FluxgateRateLimitHandler handler) {
    return new WebApplicationContextRunner()
        .withUserConfiguration(Web.class)
        .withBean(FluxgateRateLimitHandler.class, () -> handler);
  }

  private static MockMvc mvc(WebApplicationContext context) {
    return MockMvcBuilders.webAppContextSetup(context)
        .addFilters(context.getBean(FluxgateRateLimitFilter.class))
        .build();
  }

  private static Function<String, String> headers(MockHttpServletResponse response) {
    return response::getHeader;
  }

  @Test
  void theThirdCallWithinAMinuteIsRejected() {
    InMemoryRateLimitHandler limits =
        InMemoryRateLimitHandler.withRuleSet(
            FluxgateTestRules.rule("per-ip")
                .perIp()
                .band(Duration.ofMinutes(1), 2)
                .toRuleSet("api-limits"));

    app(limits)
        .run(
            context -> {
              MockMvc mvc = mvc(context);
              mvc.perform(get("/api/hello"));
              MockHttpServletResponse second =
                  mvc.perform(get("/api/hello")).andReturn().getResponse();
              MockHttpServletResponse third =
                  mvc.perform(get("/api/hello")).andReturn().getResponse();

              RateLimitHeaderAssertions.assertStandardHeaders(headers(second), 2, 0);
              RateLimitHeaderAssertions.assertRejected(third.getStatus(), headers(third));
              RateLimitHeaderAssertions.assertRetryAfterSeconds(headers(third), 1, 30);
              RateLimitHeaderAssertions.assertProblemStatus(third.getContentAsString(), 429);
            });
  }

  @Test
  void aStoreThatIsDownAnswers503WithoutAGuessedDelay() {
    app(FaultyRateLimitHandler.timingOut())
        .run(
            context -> {
              MockHttpServletResponse response =
                  mvc(context).perform(get("/api/hello")).andReturn().getResponse();

              RateLimitHeaderAssertions.assertUnavailable(
                  response.getStatus(), headers(response), false);
            });
  }
}

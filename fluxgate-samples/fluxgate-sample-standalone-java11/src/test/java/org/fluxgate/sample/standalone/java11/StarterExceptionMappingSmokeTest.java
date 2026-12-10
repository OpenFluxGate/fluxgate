package org.fluxgate.sample.standalone.java11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.handler.FluxgateRateLimitHandler;
import org.fluxgate.core.handler.RateLimitResponse;
import org.fluxgate.spring.annotation.EnableFluxgateAspect;
import org.fluxgate.spring.annotation.RateLimit;
import org.fluxgate.spring.aop.RateLimitExceededExceptionHandler;
import org.fluxgate.spring.autoconfigure.FluxgateAopAutoConfiguration;
import org.fluxgate.spring.autoconfigure.FluxgateAopExceptionHandlerAutoConfiguration;
import org.fluxgate.spring.filter.RateLimitHeaderWriter;
import org.fluxgate.spring.handler.RateLimiterUnavailableException;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/**
 * Runs the Boot 2 starter mapping of a rate limit rejection through a real DispatcherServlet. The
 * starter keeps Spring MVC off its own test classpath, so this sample, which already ships Spring
 * MVC, checks that the default advice is registered, wins over an unordered catch all advice, and
 * yields to an application bean of its type.
 */
class StarterExceptionMappingSmokeTest {

  /** A rate limited service, called by a controller, so the aspect throws instead of writing. */
  public static class OrderService {

    @RateLimit(ruleSetId = "orders")
    public String place() {
      return "placed";
    }
  }

  @RestController
  public static class OrderController {

    private final OrderService service;

    OrderController(OrderService service) {
      this.service = service;
    }

    @GetMapping("/orders")
    public String place() {
      return service.place();
    }
  }

  @Configuration(proxyBeanMethods = false)
  @EnableWebMvc
  static class Web {

    @Bean
    OrderService orderService() {
      return new OrderService();
    }

    @Bean
    OrderController orderController(OrderService service) {
      return new OrderController(service);
    }
  }

  @Configuration(proxyBeanMethods = false)
  @EnableFluxgateAspect
  static class AspectEnabled {}

  /** The usual application catch all, unordered. */
  @RestControllerAdvice
  static class CatchAllAdvice {

    @ExceptionHandler(Exception.class)
    ResponseEntity<String> handle(Exception e) {
      return ResponseEntity.status(500).body("catch-all");
    }
  }

  private static FluxgateRateLimitHandler answering(RateLimitResponse response) {
    return (RequestContext context, String ruleSetId) -> response;
  }

  private final WebApplicationContextRunner runner =
      new WebApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  FluxgateAopAutoConfiguration.class,
                  FluxgateAopExceptionHandlerAutoConfiguration.class))
          .withUserConfiguration(Web.class, AspectEnabled.class)
          .withBean(CatchAllAdvice.class);

  @Test
  void serviceRejectionIs429WithRetryAfterDespiteACatchAllAdvice() {
    runner
        .withBean(
            FluxgateRateLimitHandler.class, () -> answering(RateLimitResponse.rejected(2500L)))
        .run(
            context -> {
              assertThat(context).hasSingleBean(RateLimitExceededExceptionHandler.class);
              MockMvcBuilders.webAppContextSetup(context)
                  .build()
                  .perform(get("/orders"))
                  .andExpect(status().isTooManyRequests())
                  .andExpect(header().string("Retry-After", "3"))
                  .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                  .andExpect(content().string(Matchers.containsString("\"status\":429")));
            });
  }

  @Test
  void unavailableRateLimitingIs503WithRetryAfter() {
    runner
        .withBean(
            FluxgateRateLimitHandler.class,
            () ->
                (RequestContext context, String ruleSetId) -> {
                  throw new RateLimiterUnavailableException("circuit open", 4200L, null);
                })
        .run(
            context ->
                MockMvcBuilders.webAppContextSetup(context)
                    .build()
                    .perform(get("/orders"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string("Retry-After", "5")));
  }

  @Test
  void anApplicationHandlerBeanReplacesTheDefault() {
    runner
        .withBean(
            FluxgateRateLimitHandler.class, () -> answering(RateLimitResponse.rejected(1000L)))
        .withBean(
            "ownHandler",
            RateLimitExceededExceptionHandler.class,
            () ->
                new RateLimitExceededExceptionHandler(
                    new RateLimitHeaderWriter(false, false),
                    (request, response, result) -> response.setStatus(420)))
        .run(
            context -> {
              assertThat(context).hasSingleBean(RateLimitExceededExceptionHandler.class);
              MockMvcBuilders.webAppContextSetup(context)
                  .build()
                  .perform(get("/orders"))
                  .andExpect(status().is(420));
            });
  }

  @Test
  void notRegisteredWithoutTheAspect() {
    new WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(FluxgateAopExceptionHandlerAutoConfiguration.class))
        .withUserConfiguration(Web.class)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).doesNotHaveBean(RateLimitExceededExceptionHandler.class);
            });
  }
}

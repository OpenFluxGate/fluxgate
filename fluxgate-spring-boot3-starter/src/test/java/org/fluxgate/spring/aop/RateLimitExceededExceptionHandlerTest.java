package org.fluxgate.spring.aop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.Consumer;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.handler.FluxgateRateLimitHandler;
import org.fluxgate.core.handler.RateLimitResponse;
import org.fluxgate.spring.annotation.EnableFluxgateAspect;
import org.fluxgate.spring.annotation.RateLimit;
import org.fluxgate.spring.autoconfigure.FluxgateAopAutoConfiguration;
import org.fluxgate.spring.autoconfigure.FluxgateAopExceptionHandlerAutoConfiguration;
import org.fluxgate.spring.filter.RateLimitHeaderWriter;
import org.fluxgate.spring.handler.RateLimiterUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.ControllerAdviceBean;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

/**
 * A rate limit rejection thrown outside an MVC handler method reaches Spring MVC as
 * RateLimitExceededException. The default advice must answer 429 or 503 with a Retry After header,
 * not the 500 of an unhandled exception, unless the application maps the exception itself. This
 * starter keeps Spring MVC off its test classpath, because the only Spring MVC lines that Boot 2
 * and Boot 3 can use carry advisories without a public fix. The tests therefore let the aspect
 * throw inside a mock servlet request, call the advice directly, and pick the advice the way Spring
 * MVC does, through the Spring Web types that Spring MVC itself uses for that. The sample
 * applications run the same contract through a real DispatcherServlet.
 */
class RateLimitExceededExceptionHandlerTest {

  /** The rate limited service, called by a controller, so the aspect cannot write the response. */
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
  @EnableFluxgateAspect
  static class App {

    @Bean
    OrderService orderService() {
      return new OrderService();
    }
  }

  /** The application mapping of the exception, ordered before the default one. */
  @RestControllerAdvice
  @Order(RateLimitExceededExceptionHandler.ORDER - 1)
  static class ApplicationAdvice {

    @ExceptionHandler(RateLimitExceededException.class)
    ResponseEntity<String> handle(RateLimitExceededException e) {
      return ResponseEntity.status(418).body("own:" + e.isServiceUnavailable());
    }
  }

  /** The ubiquitous application catch all, unordered like most of them. */
  @RestControllerAdvice
  static class CatchAllAdvice {

    @ExceptionHandler(Exception.class)
    ResponseEntity<String> handle(Exception e) {
      return ResponseEntity.status(500).body("catch-all");
    }
  }

  /**
   * The bean method of the auto configuration without its class conditions, which need Spring MVC
   * on the classpath. Registered after the user configuration, as an auto configuration is.
   */
  @Configuration(proxyBeanMethods = false)
  static class HandlerBeanMethod extends FluxgateAopExceptionHandlerAutoConfiguration {}

  /** Declares its own handler in a configuration parsed after the aspect is enabled. */
  @Configuration(proxyBeanMethods = false)
  static class LaterHandlerConfig {

    @Bean
    RateLimitExceededExceptionHandler ownHandler() {
      return new RateLimitExceededExceptionHandler(
          new RateLimitHeaderWriter(false, false),
          (request, response, result) -> response.setStatus(420));
    }
  }

  private static FluxgateRateLimitHandler answering(RateLimitResponse response) {
    return (RequestContext context, String ruleSetId) -> response;
  }

  private static FluxgateRateLimitHandler throwing(RuntimeException e) {
    return (RequestContext context, String ruleSetId) -> {
      throw e;
    };
  }

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(FluxgateAopAutoConfiguration.class, HandlerBeanMethod.class))
          .withUserConfiguration(App.class);

  /** One request with its response, and the exception the service threw, if any. */
  private static final class Exchange {

    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/orders");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private String body;
    private RateLimitExceededException rejection;
  }

  /** Calls the rate limited service inside a servlet request, as the controller would. */
  private static Exchange callService(ApplicationContext context) {
    Exchange exchange = new Exchange();
    RequestContextHolder.setRequestAttributes(
        new ServletRequestAttributes(exchange.request, exchange.response));
    try {
      exchange.body = new OrderController(context.getBean(OrderService.class)).place();
    } catch (RateLimitExceededException e) {
      exchange.rejection = e;
    } finally {
      RequestContextHolder.resetRequestAttributes();
    }
    return exchange;
  }

  /** The advice Spring MVC would pick for an exception thrown by the order controller. */
  private static final class SelectedAdvice {

    private final Object bean;
    private final Method method;

    private SelectedAdvice(Object bean, Method method) {
      this.bean = bean;
      this.method = method;
    }

    Object invoke(Exception exception, Exchange exchange) throws Exception {
      Class<?>[] types = method.getParameterTypes();
      Object[] arguments = new Object[types.length];
      for (int i = 0; i < types.length; i++) {
        if (types[i].isInstance(exception)) {
          arguments[i] = exception;
        } else if (types[i].isInstance(exchange.request)) {
          arguments[i] = exchange.request;
        } else if (types[i].isInstance(exchange.response)) {
          arguments[i] = exchange.response;
        } else {
          throw new IllegalStateException("Unexpected argument " + types[i]);
        }
      }
      ReflectionUtils.makeAccessible(method);
      try {
        return method.invoke(bean, arguments);
      } catch (InvocationTargetException e) {
        throw (Exception) e.getCause();
      }
    }
  }

  /**
   * Spring MVC asks the advice beans in their order and uses the first one with any handler method
   * for the exception, however general. ControllerAdviceBean sorts them for Spring MVC, and
   * ExceptionHandlerMethodResolver finds the handler method, so this is the same selection.
   */
  private static SelectedAdvice selectAdvice(ApplicationContext context, Exception exception) {
    for (ControllerAdviceBean advice : ControllerAdviceBean.findAnnotatedBeans(context)) {
      if (!advice.isApplicableToBeanType(OrderController.class)) {
        continue;
      }
      Method method =
          new ExceptionHandlerMethodResolver(advice.getBeanType()).resolveMethod(exception);
      if (method != null) {
        return new SelectedAdvice(advice.resolveBean(), method);
      }
    }
    throw new AssertionError("No advice handles " + exception);
  }

  private void run(
      FluxgateRateLimitHandler handler, Consumer<AssertableApplicationContext> assertion) {
    runner
        .withBean(FluxgateRateLimitHandler.class, () -> handler)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertion.accept(context);
            });
  }

  /** Lets the service reject, then answers the rejection with the advice Spring MVC would pick. */
  private static Exchange rejectThroughAdvice(ApplicationContext context) throws Exception {
    Exchange exchange = callService(context);
    assertThat(exchange.rejection).isNotNull();
    selectAdvice(context, exchange.rejection).invoke(exchange.rejection, exchange);
    return exchange;
  }

  @Test
  void exceededLimitInAServiceIs429WithRetryAfter() {
    run(
        answering(RateLimitResponse.rejected(2500L)),
        context -> {
          assertThat(context).hasSingleBean(RateLimitExceededExceptionHandler.class);
          Exchange exchange = assertDoesNotThrow(() -> rejectThroughAdvice(context));
          assertThat(exchange.response.getStatus()).isEqualTo(429);
          assertThat(exchange.response.getHeader("Retry-After")).isEqualTo("3");
          assertThat(exchange.response.getContentType()).startsWith("application/problem+json");
          assertThat(contentOf(exchange)).contains("\"status\":429");
        });
  }

  @Test
  void unavailableRateLimitingInAServiceIs503WithRetryAfter() {
    run(
        throwing(new RateLimiterUnavailableException("circuit open", 4200L, null)),
        context -> {
          Exchange exchange = assertDoesNotThrow(() -> rejectThroughAdvice(context));
          assertThat(exchange.rejection.isServiceUnavailable()).isTrue();
          assertThat(exchange.response.getStatus()).isEqualTo(503);
          assertThat(exchange.response.getHeader("Retry-After")).isEqualTo("5");
          assertThat(contentOf(exchange)).contains("\"status\":503");
        });
  }

  @Test
  void unavailableWithoutAKnownDelayHasNoRetryAfter() {
    run(
        throwing(new RateLimiterUnavailableException("rule set missing")),
        context -> {
          Exchange exchange = assertDoesNotThrow(() -> rejectThroughAdvice(context));
          assertThat(exchange.response.getStatus()).isEqualTo(503);
          assertThat(exchange.response.containsHeader("Retry-After")).isFalse();
        });
  }

  @Test
  void allowedRequestsAreUntouched() {
    run(
        answering(RateLimitResponse.allowed(5L, 0L)),
        context -> {
          Exchange exchange = callService(context);
          assertThat(exchange.rejection).isNull();
          assertThat(exchange.body).isEqualTo("placed");
          assertThat(exchange.response.getStatus()).isEqualTo(200);
        });
  }

  @Test
  void anApplicationCatchAllAdviceDoesNotTurnRejectionsInto500() {
    runner
        .withBean(
            FluxgateRateLimitHandler.class, () -> answering(RateLimitResponse.rejected(1000L)))
        .withBean(CatchAllAdvice.class)
        .run(
            context -> {
              Exchange exchange = callService(context);
              SelectedAdvice selected = selectAdvice(context, exchange.rejection);
              assertThat(selected.bean).isInstanceOf(RateLimitExceededExceptionHandler.class);
              selected.invoke(exchange.rejection, exchange);
              assertThat(exchange.response.getStatus()).isEqualTo(429);
              assertThat(exchange.response.getHeader("Retry-After")).isEqualTo("1");
            });
  }

  @Test
  void anApplicationAdviceOrderedBeforeTheDefaultWins() {
    runner
        .withBean(
            FluxgateRateLimitHandler.class, () -> answering(RateLimitResponse.rejected(1000L)))
        .withBean(ApplicationAdvice.class)
        .run(
            context -> {
              Exchange exchange = callService(context);
              SelectedAdvice selected = selectAdvice(context, exchange.rejection);
              assertThat(selected.bean).isInstanceOf(ApplicationAdvice.class);
              Object answer = selected.invoke(exchange.rejection, exchange);
              assertThat(answer)
                  .isInstanceOfSatisfying(
                      ResponseEntity.class,
                      entity -> {
                        assertThat(entity.getStatusCode().value()).isEqualTo(418);
                        assertThat(entity.getBody()).isEqualTo("own:false");
                      });
            });
  }

  @Test
  void aBeanOfTheHandlerTypeReplacesTheDefault() {
    RateLimitExceededExceptionHandler own =
        new RateLimitExceededExceptionHandler(
            new RateLimitHeaderWriter(false, false),
            (request, response, result) -> response.setStatus(420));
    runner
        .withBean(
            FluxgateRateLimitHandler.class, () -> answering(RateLimitResponse.rejected(1000L)))
        .withBean("ownHandler", RateLimitExceededExceptionHandler.class, () -> own)
        .run(
            context -> {
              assertThat(context).hasSingleBean(RateLimitExceededExceptionHandler.class);
              assertThat(context.getBean(RateLimitExceededExceptionHandler.class)).isSameAs(own);
              Exchange exchange = rejectThroughAdvice(context);
              assertThat(exchange.response.getStatus()).isEqualTo(420);
            });
  }

  @Test
  void aHandlerBeanDeclaredAfterTheAspectIsEnabledReplacesTheDefault() {
    runner
        .withBean(
            FluxgateRateLimitHandler.class, () -> answering(RateLimitResponse.rejected(1000L)))
        .withUserConfiguration(LaterHandlerConfig.class)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).hasSingleBean(RateLimitExceededExceptionHandler.class);
              assertThat(context).hasBean("ownHandler");
            });
  }

  @Test
  void notRegisteredWithoutSpringMvc() {
    new WebApplicationContextRunner()
        .withConfiguration(
            AutoConfigurations.of(
                FluxgateAopAutoConfiguration.class,
                FluxgateAopExceptionHandlerAutoConfiguration.class))
        .withUserConfiguration(App.class)
        .withBean(FluxgateRateLimitHandler.class, () -> answering(RateLimitResponse.rejected(1L)))
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              assertThat(context).hasSingleBean(RateLimitAspect.class);
              assertThat(context).doesNotHaveBean(RateLimitExceededExceptionHandler.class);
            });
  }

  /**
   * Guards the advisory policy. Adding Spring MVC back as a test dependency would bring back the
   * advisories that release 0.6.0 closed, so this starter must keep its tests free of it.
   */
  @Test
  void starterTestsRunWithoutSpringMvc() {
    assertThat(
            ClassUtils.isPresent(
                "org.springframework.web.servlet.DispatcherServlet", getClass().getClassLoader()))
        .isFalse();
  }

  private static String contentOf(Exchange exchange) {
    return assertDoesNotThrow(() -> exchange.response.getContentAsString());
  }
}

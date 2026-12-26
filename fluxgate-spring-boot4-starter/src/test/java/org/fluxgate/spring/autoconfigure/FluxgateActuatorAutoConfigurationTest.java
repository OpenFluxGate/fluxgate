package org.fluxgate.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.fluxgate.core.handler.FluxgateRateLimitHandler;
import org.fluxgate.spring.actuator.FluxgateHealthIndicator;
import org.fluxgate.spring.aop.RateLimitAspect;
import org.fluxgate.spring.filter.FluxgateRateLimitFilter;
import org.fluxgate.spring.properties.FluxgateProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.actuate.endpoint.HttpCodeStatusMapper;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.CharacterEncodingFilter;

/** Tests for {@link FluxgateActuatorAutoConfiguration}. */
class FluxgateActuatorAutoConfigurationTest {

  @Configuration
  @EnableConfigurationProperties(FluxgateProperties.class)
  static class TestConfig {}

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(FluxgateActuatorAutoConfiguration.class))
          .withUserConfiguration(TestConfig.class);

  @Test
  void shouldCreateHealthIndicatorByDefault() {
    contextRunner.run(
        context -> {
          assertThat(context).hasSingleBean(FluxgateHealthIndicator.class);
        });
  }

  @Test
  void shouldNotCreateHealthIndicatorWhenDisabled() {
    contextRunner
        .withPropertyValues("fluxgate.actuator.health.enabled=false")
        .run(
            context -> {
              assertThat(context).doesNotHaveBean(FluxgateHealthIndicator.class);
            });
  }

  @Test
  void shouldCreateHealthIndicatorWithoutOptionalCheckers() {
    contextRunner.run(
        context -> {
          FluxgateHealthIndicator indicator = context.getBean(FluxgateHealthIndicator.class);
          assertThat(indicator).isNotNull();
        });
  }

  /**
   * In an executable JAR a thread of the common pool does not see the classes of the application.
   */
  @Test
  void shouldFindTheFilterAndTheAspectOnEveryThread() {
    contextRunner
        .withBean(
            FluxgateRateLimitFilter.class,
            () ->
                new FluxgateRateLimitFilter(
                    FluxgateRateLimitHandler.ALLOW_ALL, "api", new String[0], new String[0]))
        .withBean(
            RateLimitAspect.class,
            () -> new RateLimitAspect(FluxgateRateLimitHandler.ALLOW_ALL, null))
        .run(
            context -> {
              FluxgateHealthIndicator indicator = context.getBean(FluxgateHealthIndicator.class);
              Thread thread = Thread.currentThread();
              ClassLoader application = thread.getContextClassLoader();
              for (ClassLoader loader :
                  new ClassLoader[] {application, ClassLoader.getPlatformClassLoader()}) {
                thread.setContextClassLoader(loader);
                try {
                  assertThat(indicator.health().getDetails())
                      .containsEntry("filterEnabled", true)
                      .containsEntry("aspectEnabled", true);
                } finally {
                  thread.setContextClassLoader(application);
                }
              }
            });
  }

  /** An application can have its filter in a parent of the context with Actuator. */
  @Test
  void shouldFindTheFilterAndTheAspectOfAParentContextWithoutCreatingThem() {
    new ApplicationContextRunner()
        .withBean(
            FluxgateRateLimitFilter.class,
            () -> {
              throw new IllegalStateException("created");
            },
            definition -> definition.setLazyInit(true))
        .withBean(
            RateLimitAspect.class,
            () -> {
              throw new IllegalStateException("created");
            },
            definition -> definition.setLazyInit(true))
        .run(
            parent ->
                contextRunner
                    .withParent(parent)
                    .run(
                        context ->
                            assertThat(
                                    context
                                        .getBean(FluxgateHealthIndicator.class)
                                        .health()
                                        .getDetails())
                                .containsEntry("filterEnabled", true)
                                .containsEntry("aspectEnabled", true)));
  }

  /** Several filters must not look like none. */
  @Test
  void shouldFindTheFilterWhenThereAreSeveral() {
    Supplier<FluxgateRateLimitFilter> filter =
        () ->
            new FluxgateRateLimitFilter(
                FluxgateRateLimitHandler.ALLOW_ALL, "api", new String[0], new String[0]);
    contextRunner
        .withBean("first", FluxgateRateLimitFilter.class, filter)
        .withBean("second", FluxgateRateLimitFilter.class, filter)
        .run(
            context ->
                assertThat(context.getBean(FluxgateHealthIndicator.class).health().getDetails())
                    .containsEntry("filterEnabled", true));
  }

  /** A filter inside a registration is not a bean of its own. */
  @Test
  void shouldFindAFilterInsideARegistration() {
    contextRunner
        .withUserConfiguration(RegisteredFilter.class)
        .run(
            context ->
                assertThat(context.getBean(FluxgateHealthIndicator.class).health().getDetails())
                    .containsEntry("filterEnabled", true));
    contextRunner
        .withUserConfiguration(OtherRegisteredFilter.class)
        .run(
            context ->
                assertThat(context.getBean(FluxgateHealthIndicator.class).health().getDetails())
                    .containsEntry("filterEnabled", false));
  }

  @Configuration(proxyBeanMethods = false)
  static class RegisteredFilter {

    @Bean
    FilterRegistrationBean<FluxgateRateLimitFilter> apiFilter() {
      return new FilterRegistrationBean<>(
          new FluxgateRateLimitFilter(
              FluxgateRateLimitHandler.ALLOW_ALL, "api", new String[0], new String[0]));
    }
  }

  @Configuration(proxyBeanMethods = false)
  static class OtherRegisteredFilter {

    @Bean
    FilterRegistrationBean<CharacterEncodingFilter> encodingFilter() {
      return new FilterRegistrationBean<>(new CharacterEncodingFilter());
    }
  }

  /** WebFlux applications and workers have Actuator without the servlet API. */
  @Test
  void shouldNotNeedTheServletApi() throws Exception {
    List<URL> classPath = new ArrayList<>();
    for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
      String file = new File(entry).getName();
      if (!file.contains("servlet-api") && !file.contains("tomcat-embed-core")) {
        classPath.add(new File(entry).toURI().toURL());
      }
    }
    try (URLClassLoader withoutServlets =
        new URLClassLoader(classPath.toArray(new URL[0]), ClassLoader.getPlatformClassLoader())) {
      assertThatThrownBy(() -> withoutServlets.loadClass("jakarta.servlet.Filter"))
          .isInstanceOf(ClassNotFoundException.class);

      Class<?> configuration =
          withoutServlets.loadClass(FluxgateActuatorAutoConfiguration.class.getName());
      for (Method method : configuration.getDeclaredMethods()) {
        assertThatCode(method::getGenericParameterTypes).doesNotThrowAnyException();
      }
    }
  }

  // ===== R1: no replacement HttpCodeStatusMapper =====

  @Test
  void shouldNotRegisterAnHttpCodeStatusMapper() {
    contextRunner.run(context -> assertThat(context).doesNotHaveBean(HttpCodeStatusMapper.class));
  }

  @Test
  void shouldRespectUserDefinedHttpCodeStatusMapper() {
    contextRunner
        .withBean("customMapper", HttpCodeStatusMapper.class, () -> status -> 200)
        .run(
            context -> {
              assertThat(context.getBeansOfType(HttpCodeStatusMapper.class)).hasSize(1);
              assertThat(
                      context
                          .getBean(HttpCodeStatusMapper.class)
                          .getStatusCode(
                              new org.springframework.boot.health.contributor.Status("DEGRADED")))
                  .isEqualTo(200);
            });
  }
}

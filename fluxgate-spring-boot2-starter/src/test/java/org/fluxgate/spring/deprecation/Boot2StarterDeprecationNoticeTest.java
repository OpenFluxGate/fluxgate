package org.fluxgate.spring.deprecation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.lang.reflect.AnnotatedElement;
import java.util.concurrent.atomic.AtomicBoolean;
import org.fluxgate.spring.annotation.EnableFluxgateAspect;
import org.fluxgate.spring.annotation.EnableFluxgateFilter;
import org.fluxgate.spring.annotation.RateLimit;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.io.support.SpringFactoriesLoader;

class Boot2StarterDeprecationNoticeTest {

  @Test
  void warnsOncePerJvmHoweverManyApplicationsStart() {
    Logger log = mock(Logger.class);
    AtomicBoolean logged = new AtomicBoolean();

    new Boot2StarterDeprecationNotice(log, logged)
        .onApplicationEvent(mock(ApplicationReadyEvent.class));
    new Boot2StarterDeprecationNotice(log, logged)
        .onApplicationEvent(mock(ApplicationReadyEvent.class));

    verify(log, times(1)).warn(Boot2StarterDeprecationNotice.MESSAGE);
  }

  @Test
  void theWarningNamesTheRemovalTheReplacementsAndHowToSilenceIt() {
    assertThat(Boot2StarterDeprecationNotice.MESSAGE)
        .contains("removed in 0.8.0")
        .contains("fluxgate-spring-boot4-starter")
        .contains("fluxgate-spring-boot3-starter")
        .contains("Java 17")
        .contains("logging.level.org.fluxgate.spring.deprecation=ERROR");
  }

  /** The module leaves the main branch with 0.8.0, and a published jar keeps its link forever. */
  @Test
  void theLinkStaysValidAfterTheModuleIsRemoved() {
    assertThat(Boot2StarterDeprecationNotice.MESSAGE)
        .contains("/blob/v0.7.0/fluxgate-spring-boot2-starter/README.md#deprecated-in-070 ")
        .doesNotContain("/main/");
  }

  @Test
  void springBootRegistersTheListenerFromSpringFactories() {
    assertThat(
            SpringFactoriesLoader.loadFactoryNames(
                ApplicationListener.class, getClass().getClassLoader()))
        .contains(Boot2StarterDeprecationNotice.class.getName());
  }

  @Test
  void thePublicAnnotationsAreDeprecated() {
    for (AnnotatedElement annotation :
        new AnnotatedElement[] {
          RateLimit.class, EnableFluxgateFilter.class, EnableFluxgateAspect.class
        }) {
      assertThat(annotation.isAnnotationPresent(Deprecated.class))
          .as(annotation.toString())
          .isTrue();
    }
  }
}

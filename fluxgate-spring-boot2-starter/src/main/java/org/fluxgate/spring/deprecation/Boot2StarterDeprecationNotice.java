package org.fluxgate.spring.deprecation;

import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;

/**
 * Logs one warning per JVM, once the application is ready, that the Boot 2 starter is deprecated
 * and leaves FluxGate in 0.8.0. Registered in spring.factories rather than as an auto
 * configuration, so the starter keeps its nine auto configurations and its property list. An
 * application that has planned its move hides the warning by raising the
 * org.fluxgate.spring.deprecation logger to ERROR.
 */
public final class Boot2StarterDeprecationNotice
    implements ApplicationListener<ApplicationReadyEvent> {

  /** The logger an application can silence. */
  public static final String LOGGER_NAME = "org.fluxgate.spring.deprecation";

  static final String MESSAGE =
      "fluxgate-spring-boot2-starter is deprecated since FluxGate 0.7.0 and is removed in 0.8.0."
          + " Spring Boot 2.7 no longer receives open source fixes. Move to"
          + " fluxgate-spring-boot4-starter on Spring Boot 4, or to fluxgate-spring-boot3-starter"
          + " on Spring Boot 3.5. From 0.8.0 every FluxGate module requires Java 17. Migration:"
          + " https://github.com/OpenFluxGate/fluxgate/blob/v0.7.0/fluxgate-spring-boot2-starter/README.md#deprecated-in-070"
          + " (set logging.level."
          + LOGGER_NAME
          + "=ERROR to hide this warning)";

  private static final AtomicBoolean LOGGED = new AtomicBoolean();

  private final Logger log;
  private final AtomicBoolean logged;

  /** Creates the listener Spring Boot registers from spring.factories. */
  public Boot2StarterDeprecationNotice() {
    this(LoggerFactory.getLogger(LOGGER_NAME), LOGGED);
  }

  Boot2StarterDeprecationNotice(Logger log, AtomicBoolean logged) {
    this.log = log;
    this.logged = logged;
  }

  @Override
  public void onApplicationEvent(ApplicationReadyEvent event) {
    if (logged.compareAndSet(false, true)) {
      log.warn(MESSAGE);
    }
  }
}

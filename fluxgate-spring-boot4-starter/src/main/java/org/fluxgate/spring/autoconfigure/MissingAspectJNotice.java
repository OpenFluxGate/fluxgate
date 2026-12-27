package org.fluxgate.spring.autoconfigure;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Role;

/**
 * Says at startup that {@code @EnableFluxgateAspect} has no effect without AspectJ.
 *
 * <p>{@link FluxgateAopAutoConfiguration} is skipped when AspectJ is not on the class path. The
 * application then starts as usual, and no {@code @RateLimit} limits anything.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnMissingClass("org.aspectj.lang.annotation.Aspect")
@ConditionalOnProperty(name = "fluxgate.ratelimit.enabled", matchIfMissing = true)
@Lazy(false)
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
public class MissingAspectJNotice {

  private static final Logger log = LoggerFactory.getLogger(MissingAspectJNotice.class);

  /** Logs the error once per application context. */
  public MissingAspectJNotice() {
    log.error(
        "@EnableFluxgateAspect has no effect and @RateLimit limits nothing, because AspectJ is not"
            + " on the class path. Add the dependency org.springframework.boot:spring-boot-starter-aspectj.");
  }
}

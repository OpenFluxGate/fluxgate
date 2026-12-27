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
 * Says at startup that {@code fluxgate.mongo.enabled=true} is set without the MongoDB module.
 *
 * <p>{@link FluxgateMongoAutoConfiguration} is skipped when the module is not on the class path.
 * The application then starts as usual and reads no rules from MongoDB.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnMissingClass("org.fluxgate.adapter.mongo.rule.MongoRuleSetProvider")
@ConditionalOnProperty(prefix = "fluxgate.mongo", name = "enabled", havingValue = "true")
@Lazy(false)
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
class MissingMongoModuleNotice {

  private static final Logger log = LoggerFactory.getLogger(MissingMongoModuleNotice.class);

  /** Logs the warning once per application context. */
  MissingMongoModuleNotice() {
    log.warn(
        "fluxgate.mongo.enabled=true, but the fluxgate-mongo-adapter dependency is missing. No"
            + " rules are read from MongoDB, no events are stored there, and an active FluxGate"
            + " health check reports DEGRADED.");
  }
}

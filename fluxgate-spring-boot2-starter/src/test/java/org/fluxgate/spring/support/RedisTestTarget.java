package org.fluxgate.spring.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.junit.jupiter.api.Assumptions;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The Redis the starter tests run against: the one named by {@code FLUXGATE_REDIS_URI}, else a
 * container shared by the JVM. Without either the calling test is skipped.
 */
public final class RedisTestTarget {

  private static final String BUCKET_PREFIX = "fluxgate:bucket:";

  private static GenericContainer<?> container;

  private RedisTestTarget() {}

  /**
   * Returns the URI of the Redis to test against, or skips the calling test.
   *
   * @return a {@code redis://} URI
   */
  public static synchronized String uri() {
    String supplied = System.getenv("FLUXGATE_REDIS_URI");
    if (supplied != null && !supplied.trim().isEmpty()) {
      return supplied.trim();
    }
    if (container == null) {
      Assumptions.assumeTrue(
          dockerIsAvailable(), "Skipped: neither FLUXGATE_REDIS_URI nor Docker is available");
      GenericContainer<?> redis =
          new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
      redis.start();
      container = redis;
    }
    return "redis://" + container.getHost() + ":" + container.getMappedPort(6379);
  }

  /**
   * Returns a provider that enumerates only the buckets of rule sets whose id starts with {@code
   * ruleSetIdPrefix}.
   *
   * <p>A full reload deletes every bucket there is. The Redis under test may be shared, so a test
   * of a full reload has to be kept from deleting the buckets of others.
   *
   * @param delegate the real connection
   * @param ruleSetIdPrefix prefix of the rule set ids of the calling test
   * @return the restricted provider
   */
  public static RedisConnectionProvider restrictedTo(
      RedisConnectionProvider delegate, String ruleSetIdPrefix) {
    return (RedisConnectionProvider)
        Proxy.newProxyInstance(
            RedisConnectionProvider.class.getClassLoader(),
            new Class<?>[] {RedisConnectionProvider.class},
            (proxy, method, args) -> {
              if ("scanKeys".equals(method.getName()) && (BUCKET_PREFIX + "*").equals(args[0])) {
                args[0] = BUCKET_PREFIX + "{" + ruleSetIdPrefix + "*";
              }
              try {
                return method.invoke(delegate, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            });
  }

  /**
   * Deletes every key of the calling test.
   *
   * @param provider the connection to use
   * @param runId the token that is part of every rule set id of the test
   */
  public static void deleteKeys(RedisConnectionProvider provider, String runId) {
    List<String> keys = provider.scanKeys("fluxgate:*" + runId + "*", 500L);
    if (!keys.isEmpty()) {
      provider.del(keys.toArray(new String[0]));
    }
  }

  private static boolean dockerIsAvailable() {
    try {
      return DockerClientFactory.instance().isDockerAvailable();
    } catch (RuntimeException | LinkageError e) {
      return false;
    }
  }
}

package org.fluxgate.redis.connection;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.lettuce.core.cluster.RedisClusterClient;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.api.sync.RedisAdvancedClusterCommands;
import io.lettuce.core.resource.ClientResources;
import java.util.List;
import org.fluxgate.core.exception.RedisConnectionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Regression tests for H-13: shutting the client down must not be skipped because closing the
 * connection threw, or the Netty event loop group leaks for the rest of the JVM's life.
 */
@ExtendWith(MockitoExtension.class)
class RedisConnectionCloseTest {

  @Mock private RedisClient redisClient;
  @Mock private StatefulRedisConnection<String, String> statefulConnection;
  @Mock private RedisCommands<String, String> commands;

  @Mock private RedisClusterClient clusterClient;
  @Mock private StatefulRedisClusterConnection<String, String> statefulClusterConnection;
  @Mock private RedisAdvancedClusterCommands<String, String> clusterCommands;

  @Test
  @DisplayName("Standalone: the client is shut down even when the connection fails to close")
  void standaloneShouldShutDownTheClientWhenTheConnectionThrows() {
    doThrow(new RuntimeException("connection already gone")).when(statefulConnection).close();

    StandaloneRedisConnection connection =
        new StandaloneRedisConnection(redisClient, statefulConnection, commands);

    connection.close();

    verify(statefulConnection).close();
    verify(redisClient).shutdown();
  }

  @Test
  @DisplayName("Standalone: a failing client shutdown is swallowed, not propagated")
  void standaloneShouldNotPropagateAFailingShutdown() {
    doThrow(new RuntimeException("already shut down")).when(redisClient).shutdown();

    StandaloneRedisConnection connection =
        new StandaloneRedisConnection(redisClient, statefulConnection, commands);

    connection.close();

    verify(redisClient).shutdown();
  }

  @Test
  @DisplayName("Cluster: the client is shut down even when the connection fails to close")
  void clusterShouldShutDownTheClientWhenTheConnectionThrows() {
    doThrow(new RuntimeException("connection already gone"))
        .when(statefulClusterConnection)
        .close();

    ClusterRedisConnection connection =
        new ClusterRedisConnection(clusterClient, statefulClusterConnection, clusterCommands);

    connection.close();

    verify(statefulClusterConnection).close();
    verify(clusterClient).shutdown();
  }

  /** The clients of Lettuce 6.1, which Spring Boot 2.7 manages, have no close method. */
  @Test
  @DisplayName("Standalone: a failed first connect shuts the client down and keeps its cause")
  void standaloneShouldShutDownTheClientWhenTheFirstConnectFails() {
    RuntimeException refused = new RuntimeException("connection refused");
    when(redisClient.connect()).thenThrow(refused);

    try (MockedStatic<RedisClient> factory = mockStatic(RedisClient.class)) {
      factory
          .when(() -> RedisClient.create(any(ClientResources.class), any(RedisURI.class)))
          .thenReturn(redisClient);

      assertThatThrownBy(() -> new StandaloneRedisConnection("redis://127.0.0.1:1"))
          .isInstanceOf(RedisConnectionException.class)
          .hasCause(refused);
    }

    verify(redisClient).shutdown();
    verify(redisClient, never()).close();
  }

  /** The clients of Lettuce 6.1, which Spring Boot 2.7 manages, have no close method. */
  @Test
  @DisplayName("Cluster: a failed first connect shuts the client down and keeps its cause")
  void clusterShouldShutDownTheClientWhenTheFirstConnectFails() {
    RuntimeException refused = new RuntimeException("connection refused");
    when(clusterClient.connect()).thenThrow(refused);

    try (MockedStatic<RedisClusterClient> factory = mockStatic(RedisClusterClient.class)) {
      factory
          .when(() -> RedisClusterClient.create(any(ClientResources.class), anyIterable()))
          .thenReturn(clusterClient);

      assertThatThrownBy(() -> new ClusterRedisConnection(List.of("redis://127.0.0.1:1")))
          .isInstanceOf(RedisConnectionException.class)
          .hasCause(refused);
    }

    verify(clusterClient).shutdown();
    verify(clusterClient, never()).close();
  }
}

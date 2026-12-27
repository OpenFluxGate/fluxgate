package org.fluxgate.redis.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.cluster.RedisClusterClient;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Lettuce shares one DNS resolver between all clients of a process. A lookup stays in it for good
 * when the client that asked is shut down before the answer arrives, and every later lookup of that
 * name waits for it.
 */
class RedisClientsTest {

  private static final RedisURI NOBODY_LISTENS = RedisURI.create("redis://127.0.0.1:1");

  @Test
  @DisplayName("no client uses the DNS resolver of another client")
  void shouldGiveEachClientItsOwnResolver() {
    RedisClient standalone = RedisClients.create(NOBODY_LISTENS);
    RedisClusterClient cluster = RedisClients.createCluster(List.of(NOBODY_LISTENS));
    RedisClient madeByTheApplication = RedisClient.create(NOBODY_LISTENS);
    try {
      assertThat(List.of(standalone, cluster, madeByTheApplication))
          .extracting(client -> client.getResources().addressResolverGroup())
          .hasOnlyElementsOfType(DnsAddressResolverGroup.class)
          .doesNotHaveDuplicates();
    } finally {
      RedisClients.shutdown(standalone);
      RedisClients.shutdown(cluster);
      madeByTheApplication.shutdown();
    }
  }

  @Test
  @DisplayName("the threads of a client end with it")
  void shouldEndTheThreadsOfTheClient() {
    RedisClient client = RedisClients.create(NOBODY_LISTENS);
    ClientResources resources = client.getResources();
    assertThatThrownBy(client::connect).isInstanceOf(RedisConnectionException.class);

    RedisClients.shutdown(client);

    assertThat(resources.eventExecutorGroup().isTerminated()).isTrue();
  }

  @Test
  @DisplayName("the threads of a client end even when the client fails to shut down")
  void shouldEndTheThreadsWhenTheClientFailsToShutDown() {
    ClientResources resources = DefaultClientResources.create();
    AbstractRedisClient client = mock(AbstractRedisClient.class);
    when(client.getResources()).thenReturn(resources);
    doThrow(new IllegalStateException("already gone")).when(client).shutdown();

    assertThatThrownBy(() -> RedisClients.shutdown(client)).hasMessage("already gone");

    assertThat(resources.eventExecutorGroup().isTerminated()).isTrue();
  }
}

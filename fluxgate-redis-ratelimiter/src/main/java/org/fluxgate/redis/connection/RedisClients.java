package org.fluxgate.redis.connection;

import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.cluster.RedisClusterClient;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.Transports;
import io.netty.channel.socket.SocketChannel;
import io.netty.resolver.AddressResolverGroup;
import io.netty.resolver.dns.DefaultDnsCache;
import io.netty.resolver.dns.DefaultDnsCnameCache;
import io.netty.resolver.dns.DnsAddressResolverGroup;
import io.netty.resolver.dns.DnsNameResolverBuilder;
import java.util.concurrent.TimeUnit;

/**
 * Creates and shuts down the Lettuce clients of FluxGate, each of them with a name resolver of its
 * own.
 *
 * <p>Where the DNS resolver of Netty is present, Lettuce shares one resolver between all clients of
 * the process, and a lookup joins a running lookup of the same name. A lookup never ends when its
 * client is shut down before the answer arrives. With the shared resolver every later client waits
 * for that lookup, so one short DNS outage could keep Redis out of reach until the process
 * restarts.
 *
 * <p><strong>Internal, not part of the supported API, may change without notice.</strong> It is
 * public only because the Spring Boot starters use it too.
 *
 * @since 0.7.0
 */
public final class RedisClients {

  private static final long SHUTDOWN_TIMEOUT_SECONDS = 2;

  private RedisClients() {}

  /**
   * Creates a client for one Redis server.
   *
   * @param uri the address of the server
   * @return the client, to be shut down with {@link #shutdown(AbstractRedisClient)}
   */
  public static RedisClient create(RedisURI uri) {
    ClientResources resources = resources();
    try {
      return RedisClient.create(resources, uri);
    } catch (RuntimeException e) {
      shutdown(resources);
      throw e;
    }
  }

  /**
   * Creates a client for a Redis Cluster.
   *
   * @param uris the addresses of the nodes to start from
   * @return the client, to be shut down with {@link #shutdown(AbstractRedisClient)}
   */
  public static RedisClusterClient createCluster(Iterable<RedisURI> uris) {
    ClientResources resources = resources();
    try {
      return RedisClusterClient.create(resources, uris);
    } catch (RuntimeException e) {
      shutdown(resources);
      throw e;
    }
  }

  /**
   * Shuts down a client that this class created, together with the threads that only it uses.
   *
   * @param client the client to shut down
   */
  public static void shutdown(AbstractRedisClient client) {
    ClientResources resources = client.getResources();
    try {
      // Lettuce 6.1, which Spring Boot 2.7 manages, has no close method on its clients.
      client.shutdown();
    } finally {
      // Lettuce leaves resources alone that were handed to it.
      if (resources != null) {
        shutdown(resources);
      }
    }
  }

  private static void shutdown(ClientResources resources) {
    resources
        .shutdown(0, SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .awaitUninterruptibly(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  private static ClientResources resources() {
    DefaultClientResources.Builder builder = DefaultClientResources.builder();
    try {
      builder.addressResolverGroup(DnsResolver.create());
    } catch (LinkageError e) {
      // Without the DNS resolver of Netty, Lettuce asks the JDK, where no lookup waits for another.
    }
    return builder.build();
  }

  /** Loaded only when a client is created, because the DNS resolver of Netty is optional. */
  private static final class DnsResolver {

    /** Has the settings of the resolver that Lettuce shares. */
    static AddressResolverGroup<?> create() {
      return new DnsAddressResolverGroup(
          new DnsNameResolverBuilder()
              .channelType(Transports.datagramChannelClass())
              .socketChannelType(Transports.socketChannelClass().asSubclass(SocketChannel.class))
              .cnameCache(new DefaultDnsCnameCache())
              .resolveCache(new DefaultDnsCache()));
    }
  }
}

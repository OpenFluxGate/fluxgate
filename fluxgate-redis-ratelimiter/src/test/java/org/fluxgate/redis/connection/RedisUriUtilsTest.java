package org.fluxgate.redis.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.lettuce.core.RedisURI;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.fluxgate.core.util.RedisUris;
import org.fluxgate.redis.connection.RedisConnectionProvider.RedisMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Unit tests for {@link RedisUriUtils}. */
class RedisUriUtilsTest {

  @Test
  void defaultTimeoutShouldBeFiveSeconds() {
    assertThat(RedisUriUtils.DEFAULT_TIMEOUT).isEqualTo(Duration.ofSeconds(5));
  }

  // ===== detectMode =====

  @ParameterizedTest
  @CsvSource({
    "redis://localhost:6379, STANDALONE",
    "redis://localhost:6379/2, STANDALONE",
    "rediss://localhost:6380, STANDALONE",
    "'redis://node1:6379,redis://node2:6379', CLUSTER",
    "'redis://node1:6379, redis://node2:6379', CLUSTER",
    "'localhost:6379,localhost:6380', CLUSTER",
  })
  void shouldDetectMode(String uri, RedisMode expected) {
    assertThat(RedisUriUtils.detectMode(uri)).isEqualTo(expected);
  }

  @Test
  @DisplayName("A comma inside the credentials does not make a URI a cluster")
  void shouldIgnoreCommasInsideCredentials() {
    assertThat(RedisUriUtils.detectMode("redis://:pa,ss@localhost:6379"))
        .isEqualTo(RedisMode.STANDALONE);
    assertThat(RedisUriUtils.detectMode("redis://user:pa,ss@localhost:6379"))
        .isEqualTo(RedisMode.STANDALONE);
    assertThat(RedisUriUtils.detectMode("redis://:pa,ss@node1:6379,redis://:pa,ss@node2:6379"))
        .isEqualTo(RedisMode.CLUSTER);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   "})
  void shouldDefaultToStandaloneForBlankUris(String uri) {
    assertThat(RedisUriUtils.detectMode(uri)).isEqualTo(RedisMode.STANDALONE);
  }

  @Test
  void shouldDefaultToStandaloneForNullUri() {
    assertThat(RedisUriUtils.detectMode(null)).isEqualTo(RedisMode.STANDALONE);
  }

  // ===== splitNodes =====

  @Test
  void shouldSplitNodesInFrontOfEachScheme() {
    assertThat(RedisUriUtils.splitNodes("redis://:pa,ss@node1:6379,redis://:pa,ss@node2:6379"))
        .containsExactly("redis://:pa,ss@node1:6379", "redis://:pa,ss@node2:6379");
  }

  @Test
  void shouldTrimAndDropEmptyNodes() {
    assertThat(RedisUriUtils.splitNodes("redis://node1:6379, redis://node2:6379,"))
        .containsExactly("redis://node1:6379", "redis://node2:6379");
  }

  @Test
  void shouldReturnEmptyListForBlankUri() {
    assertThat(RedisUriUtils.splitNodes(null)).isEmpty();
    assertThat(RedisUriUtils.splitNodes("  ")).isEmpty();
  }

  // ===== mask =====

  @ParameterizedTest
  @CsvSource({
    // the password-only form the docs recommend - the old regex leaked this one
    "redis://:s3cr3t@localhost:6379, localhost:6379",
    "redis://user:s3cr3t@localhost:6379, localhost:6379",
    "redis://localhost:6379, localhost:6379",
    "redis://localhost:6379/3, localhost:6379/3",
    "redis://localhost:6379?password=s3cr3t, localhost:6379",
    "redis://user:s3cr3t@localhost:6379/1?timeout=10s, localhost:6379/1",
  })
  void shouldMaskEverythingButTheEndpoint(String uri, String expected) {
    assertThat(RedisUriUtils.mask(uri)).isEqualTo(expected);
  }

  @Test
  void shouldMaskEveryNodeOfAClusterUri() {
    assertThat(RedisUriUtils.mask("redis://:pw@node1:6379,redis://:pw@node2:6380"))
        .isEqualTo("node1:6379,node2:6380");
  }

  /** The expected texts are those of 0.5.1. */
  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "redis://:p,w@localhost:6379 | localhost:6379",
        "redis://user:p@w@localhost/1 | localhost:6379/1",
        "redis://:p%2Fw%3F%23%40@localhost:6379 | localhost:6379",
        "redis://:pw@localhost:6379/2?clientName=a@b | localhost:6379/2",
        "redis://localhost?timeout=5s;CLIENTNAME=a/b?c@d | localhost:6379",
        "rediss://:pw@localhost:6380?libraryName=a@b&libraryVersion=1@2 | localhost:6380",
        "redis://:pw@n1:6379, redis://:p,w@n2:6380/1?clientName=a@b | n1:6379,n2:6380/1",
        "redis://n1:6379?clientName=a@b,redis://:pw@n2:6379 | n1:6379,n2:6379",
        "redis://:pw@n1:6379,n2:6380?clientName=a@b | n1:6379,<unparseable redis uri>",
        "n1:6379,n2:6380 | <unparseable redis uri>,<unparseable redis uri>",
        "redis://[::1]:6380?clientName=a@b | [::1]:6380",
        "redis://::1?clientName=a@b | ::1:6379",
        "redis://2001:db8:0:0:0:0:0:7?clientName=a@b | 2001:db8:0:0:0:0:0:7:6379",
        "redis://fe80::1%25en0?clientName=a@b | fe80::1%en0:6379",
        "redis-socket:///tmp/r@dis.sock | unix:/tmp/r@dis.sock",
        "redis-socket://:pw@/tmp/r@dis.sock?database=2 | unix:/tmp/r@dis.sock/2",
        "redis-sentinel://:pw@h1:26379/1#mymaster | null:6379/1",
      })
  void shouldKeepTheRenderingOfAddressesThatAreValidAsWritten(String uri, String expected) {
    assertThat(RedisUriUtils.mask(uri)).isEqualTo(expected);
  }

  @Test
  @DisplayName("Every query parameter that Lettuce reads may hold an at sign")
  void shouldAcceptAnAtSignInEveryParameterOfLettuce() throws Exception {
    List<String> names = new ArrayList<>();
    for (Field field : RedisURI.class.getFields()) {
      if (field.getName().startsWith("PARAMETER_NAME_")) {
        names.add((String) field.get(null));
      }
    }

    assertThat(names).contains("clientName", "db");
    assertThat(names)
        .allSatisfy(
            name ->
                assertThatCode(
                        () ->
                            RedisUris.requireEncodedCredentials(
                                "redis://localhost?" + name + "=a@b"))
                    .doesNotThrowAnyException());
  }

  @Test
  void shouldNeverEchoAnUnparseableUri() {
    assertThat(RedisUriUtils.mask("not a uri at all")).doesNotContain("not a uri");
    assertThat(RedisUriUtils.mask("redis://:p@ss,w0rd@redis-a:7000"))
        .isEqualTo("<unparseable redis uri>");
    assertThat(RedisUriUtils.mask(null)).isEqualTo("null");
    assertThat(RedisUriUtils.mask("   ")).isEqualTo("<empty redis uri>");
  }
}

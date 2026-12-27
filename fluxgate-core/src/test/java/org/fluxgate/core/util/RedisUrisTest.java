package org.fluxgate.core.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class RedisUrisTest {

  @ParameterizedTest
  @CsvSource({
    "redis://localhost:6379, false",
    "redis://localhost:6379/2, false",
    "rediss://localhost:6380, false",
    "'redis://node1:6379,redis://node2:6379', true",
    "'redis://node1:6379, redis://node2:6379', true",
    "'localhost:6379,localhost:6380', true",
    "'redis://:pa,ss@localhost:6379', false",
    "'redis://user:p,w@localhost:6379/1', false",
    "'redis://:s,1@n1:6379,redis://:s,1@n2:6379', true",
    "'redis://:p@n1,u@n2', true",
    "'redis://n1:6379,n2:6380?clientName=a@b', true",
    "'redis://host:6379?clientName=a@b', false",
    "'redis://:p@ss@host:6379', false",
  })
  void isCluster(String uri, boolean expected) {
    assertThat(RedisUris.isCluster(uri)).isEqualTo(expected);
  }

  @Test
  void blankIsNotACluster() {
    assertThat(RedisUris.isCluster(null)).isFalse();
    assertThat(RedisUris.isCluster("  ")).isFalse();
  }

  @Test
  void splitKeepsCommasInsideCredentials() {
    assertThat(RedisUris.splitNodes("redis://:s,1@n1:6379, redis://:t,2@n2:6379"))
        .containsExactly("redis://:s,1@n1:6379", "redis://:t,2@n2:6379");
  }

  @Test
  void splitWithoutSchemesUsesPlainCommas() {
    assertThat(RedisUris.splitNodes(",a:1,b:2,")).containsExactly("a:1", "b:2");
  }

  @Test
  void splitOfBlankIsEmpty() {
    assertThat(RedisUris.splitNodes(null)).isEmpty();
    assertThat(RedisUris.splitNodes(" ")).isEmpty();
  }

  @Test
  void singleSchemeKeepsCommaInPassword() {
    assertThat(RedisUris.splitNodes("redis://:pa,ss@host:6379"))
        .containsExactly("redis://:pa,ss@host:6379");
    assertThat(RedisUris.splitNodes("redis://:pa,ss@n1:6379,n2:6380"))
        .containsExactly("redis://:pa,ss@n1:6379", "n2:6380");
  }

  @Test
  void credentialsEndInTheFirstNodesAuthority() {
    // a comma between two '@' separates nodes: hosts never contain '@'
    assertThat(RedisUris.splitNodes("redis://:p@n1,u@n2")).containsExactly("redis://:p@n1", "u@n2");
    // an '@' in the query is not the end of the credentials
    assertThat(RedisUris.splitNodes("redis://n1:6379,n2:6380?clientName=a@b"))
        .containsExactly("redis://n1:6379", "n2:6380?clientName=a@b");
    // an '@' inside the password still belongs to the credentials
    assertThat(RedisUris.splitNodes("redis://:p@ss@n1:6379,n2:6380"))
        .containsExactly("redis://:p@ss@n1:6379", "n2:6380");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "redis://:pa/ss@host:6379",
        "redis://:pa?ss@host:6379/1",
        "redis://:pa#ss@host:6379",
        "redis://:/@host",
        "redis://:pa/s?s#s@host",
        "redis://user:pa#ss@host:6379",
        "redis://user:2026?ss@host:6379",
        "rediss://user:pa/ss@host:6379",
        "redis+ssl://:pa?ss@host:6379",
        // a password without a colon
        "redis://pa/ss@host:6379",
        "redis://pa?ss@host:6379",
        "redis://pa#ss@host:6379",
        "redis://pa?s=s@host:6379",
        // together with a comma or an at sign
        "redis://:pa?s,s@host:6379",
        "redis://:p,a/ss@host:6379",
        "redis://:p@a#ss@host:6379",
        "redis://:pa#s@s@host:6379",
        // with a line end, as from a file
        "redis://:pa#s,s@host:6379\n",
        // a password that looks like a parameter of Lettuce
        "redis://:pa?clientName=ss@host:6379",
        "redis://user:pa?x&db=ss@host:6379",
        "redis://pa?x?clientName=ss@host:6379",
        "redis://pa?db=1&s=s@host:6379",
        // any node of a list
        "redis://:pa#ss@n1:6379,redis://:pw@n2:6379",
        "redis://:pw@n1:6379, redis://pa?s,s@n2:6379",
        "redis://n1:6379,redis://n2:6379?clientName=a@b,rediss://user:pa/ss@n3:6379",
        "redis://:pa#ss@n1:6379,n2:6379",
        "redis-sentinel://:pa#ss@n1:26379,n2:26379?sentinelMasterId=main",
        "redis-socket://:pa/ss@/tmp/redis.sock",
        "redis-socket://pa/ss@/tmp/redis.sock",
      })
  void refusesAnUnencodedCharacterInThePassword(String uri) {
    // A comma in such a password must not tear it into nodes.
    assertThat(RedisUris.splitNodes(uri)).containsExactly(uri.trim());
    assertThatThrownBy(() -> RedisUris.requireEncodedCredentials(uri))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "Invalid Redis URI: the characters / ? # must be percent-encoded in the password"
                + " (%2F, %3F, %23)");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "redis://host:6379",
        "redis://:p,a@ss@host:6379/2",
        "redis://:pa%2Fs%3Fs%23@host:6379",
        "redis://user:pw@host:6379/2?clientName=a@b&timeout=5s",
        "redis://user:p@s:s@host?clientName=a@b",
        "redis://host:6379?CLIENTNAME=a@b;libraryName=a/b?c@d",
        "redis://my_host?clientName=a@b",
        "redis://host:?clientName=a@b",
        "redis://host:port/2",
        "redis://[::1]:6379?clientName=a@b",
        "redis://::1?clientName=a@b",
        "redis://2001:db8:0:0:0:0:0:7?clientName=a@b",
        "redis://fe80::1%25en0?clientName=a@b",
        "redis://n1:6379?clientName=a@b,redis://:pw@n2:6379?clientName=a@b",
        "redis://:pw@n1:6379, n2:6380,[::1]:6379?clientName=a@b",
        "n1:6379,n2:6379",
        "redis-sentinel://:pw@n1:26379,n2:26379/0#main",
        "redis-sentinel://n1,n2:26379?sentinelMasterId=main@site",
        "redis-socket:///tmp/r@dis.sock",
        "redis-socket://:pw@/tmp/r@dis.sock?database=2",
        "redis-socket://host/tmp/r@dis.sock",
      })
  void acceptsEveryOtherAddress(String uri) {
    assertThatCode(() -> RedisUris.requireEncodedCredentials(uri)).doesNotThrowAnyException();
  }

  @Test
  void acceptsAMissingAddress() {
    assertThatCode(() -> RedisUris.requireEncodedCredentials(null)).doesNotThrowAnyException();
    assertThatCode(() -> RedisUris.requireEncodedCredentials(" ")).doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        // an address without a host
        ":pa55",
        ":12345",
        ":pa55:6379",
        "user:pa55",
        "user:pa:55",
        "::pa55",
        ":6379",
      })
  void refusesCredentialsInPlaceOfAHost(String host) {
    assertThatThrownBy(() -> RedisUris.requireHost(host))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "Invalid Redis URI: the host is missing or invalid. Every node needs its own scheme,"
                + " for example redis://node1:6379,redis://node2:6379");
  }

  /** Lettuce 6.1 reads the end of a password with an at sign like this. */
  @ParameterizedTest
  @ValueSource(strings = {"ss@host", "ss@host:6379", "s@s@10.0.0.7:6379", "ss@::1", ":p@my_host"})
  void refusesAHostWithTheEndOfAPassword(String host) {
    assertThatThrownBy(() -> RedisUris.requireHost(host))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "Invalid Redis URI: an @ in the user name or the password must be percent-encoded"
                + " (%40), and Lettuce 6.1 accepts no underscore in the host name");
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "host",
        "my_host",
        "my_host:6379",
        "redis-0.redis.example.com",
        "10.0.0.7",
        "::1",
        "::ffff:10.0.0.7",
        "2001:db8:0:0:0:0:0:7",
        "fe80::1%en0",
        "[::1]",
        "[fe80::1%en0]:6379",
      })
  void acceptsEveryOtherHost(String host) {
    assertThatCode(() -> RedisUris.requireHost(host)).doesNotThrowAnyException();
  }

  @Test
  void aCommaInARefusedPasswordIsNotACluster() {
    assertThat(RedisUris.isCluster("redis://:pa?s,s@host:6379")).isFalse();
  }
}

package org.fluxgate.core.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dependency-free string helpers for Redis connection URIs, shared by every module that has to tell
 * a standalone URI from a cluster node list.
 *
 * <p>Both helpers are credential-aware: a comma inside the user info (for example {@code
 * redis://:pa,ss@host:6379}) is part of the password and never a node separator.
 *
 * @since 0.4.0
 */
public final class RedisUris {

  private static final String SCHEME_SEPARATOR = "://";

  /** The comma in front of the next address with a scheme. */
  private static final String NEXT_ADDRESS = ",(?=\\s*redis[a-z+-]*" + SCHEME_SEPARATOR + ")";

  /** An address in five groups, which are scheme, authority, path, query and fragment. */
  private static final Pattern ADDRESS =
      Pattern.compile(
          "(?s)\\s*(redis[a-z+-]*)" + SCHEME_SEPARATOR + "([^/?#]*)([^?#]*)(\\?[^#]*|)(#.*|)");

  /** A query parameter that Lettuce reads. */
  private static final Pattern PARAMETER =
      Pattern.compile(
          "(?i)(?<=^\\?|[&;])(timeout|database|db|sentinelMasterId|clientName|libraryName"
              + "|libraryVersion|verifyPeer)=[^&;]*");

  /** An IPv6 address without brackets, with or without a zone. */
  private static final String IPV6 =
      "([0-9a-fA-F:.]*::[0-9a-fA-F:.]*|([0-9a-fA-F]+:){6,7}[0-9a-fA-F.]+)(%[^:,]*)?";

  /** Nothing, or a name or IP address with or without a port. */
  private static final String HOST = "\\s*((\\[[^\\]]*\\]|" + IPV6 + "|[^:,\\s]+)(:\\d*)?)?\\s*";

  private static final Pattern ONE_HOST = Pattern.compile(HOST);

  private static final Pattern HOSTS = Pattern.compile(HOST + "(," + HOST + ")*");

  private RedisUris() {
    // Utility class
  }

  /**
   * Refuses an address whose user name or password holds a slash, a question mark or a number sign
   * that is not percent encoded.
   *
   * <p>Such a character ends the authority. A parser then takes the start of the password for the
   * host, and logs and exceptions show the host. Call this before you parse an address.
   *
   * @param uri single URI or comma separated URIs, may be null
   * @throws IllegalArgumentException if such a character must be encoded, with a message that shows
   *     no part of the URI
   * @since 0.7.0
   */
  public static void requireEncodedCredentials(String uri) {
    if (uri != null && hasUnencodedCredentials(uri)) {
      throw new IllegalArgumentException(
          "Invalid Redis URI: the characters / ? # must be percent-encoded in the password"
              + " (%2F, %3F, %23)");
    }
  }

  /**
   * Refuses the host of a parsed address if it cannot be a host.
   *
   * <p>In an address without a host, a parser takes the user name and the password for the host.
   * Older versions of Lettuce end a password at its first at sign and take the rest for the host.
   * Call this after you parse an address, before you connect to the host or show it.
   *
   * @param host host of a parsed address, may be null
   * @throws IllegalArgumentException if this is no host, with a message that does not show it
   * @since 0.7.0
   */
  public static void requireHost(String host) {
    if (host == null) {
      return;
    }
    if (host.indexOf('@') >= 0) {
      throw new IllegalArgumentException(
          "Invalid Redis URI: an @ in the user name or the password must be percent-encoded (%40),"
              + " and Lettuce 6.1 accepts no underscore in the host name");
    }
    if (!ONE_HOST.matcher(host).matches()) {
      throw new IllegalArgumentException(
          "Invalid Redis URI: the host is missing or invalid. Every node needs its own scheme, for"
              + " example redis://node1:6379,redis://node2:6379");
    }
  }

  /**
   * Tells whether a URI string lists several nodes.
   *
   * <p>A cluster is recognised either by more than one URI scheme or by a comma that sits outside
   * the credentials.
   *
   * @param uri single URI or comma-separated URIs, may be null
   * @return {@code true} if the string describes a cluster, {@code false} for a single node or a
   *     null/blank string
   */
  public static boolean isCluster(String uri) {
    if (uri == null || uri.trim().isEmpty()) {
      return false;
    }
    if (countSchemes(uri) > 1) {
      return true;
    }
    return !hasUnencodedCredentials(uri) && uri.indexOf(',', authorityStart(uri)) >= 0;
  }

  /**
   * Splits a comma-separated list of node URIs.
   *
   * <p>When every node carries its own scheme the split happens only in front of a scheme, so a
   * comma inside a password does not tear a node in two. With a single scheme only commas after the
   * first node's credentials separate nodes, so {@code redis://:pa,ss@n1:6379,n2:6380} yields
   * {@code redis://:pa,ss@n1:6379} and {@code n2:6380}. Without any scheme the list is split on
   * plain commas.
   *
   * <p>A string that {@link #requireEncodedCredentials(String)} refuses stays in one piece.
   *
   * @param uri single URI or comma-separated URIs, may be null
   * @return the individual URIs, trimmed, without empty entries
   */
  public static List<String> splitNodes(String uri) {
    if (uri == null || uri.trim().isEmpty()) {
      return Collections.emptyList();
    }
    if (hasUnencodedCredentials(uri)) {
      // A comma in such a password looks like one between two nodes.
      return Collections.singletonList(uri.trim());
    }

    // Leading and trailing separators are dropped first so that the scheme-aware split below
    // does not leave a stray comma glued to the last node.
    String normalised = uri.trim().replaceAll("^,+|,+$", "");
    String[] parts;
    if (countSchemes(normalised) > 1) {
      parts = normalised.split(",(?=\\s*[A-Za-z][A-Za-z0-9+.\\-]*" + SCHEME_SEPARATOR + ")");
    } else {
      // a comma inside the credentials belongs to the password, not to the node list
      int authority = authorityStart(normalised);
      parts = normalised.substring(authority).split(",");
      parts[0] = normalised.substring(0, authority) + parts[0];
    }

    List<String> nodes = new ArrayList<>(parts.length);
    for (String part : parts) {
      String trimmed = part.trim();
      if (!trimmed.isEmpty()) {
        nodes.add(trimmed);
      }
    }
    return nodes;
  }

  /**
   * Whether an at sign behind the host can only be the end of credentials.
   *
   * <p>It may also stand in the path of a socket or in the value of a query parameter that Lettuce
   * reads, if the text in front can be a host. In another parameter and in the fragment it counts
   * as the end of credentials, because an address with a password and no colon looks the same.
   */
  private static boolean hasUnencodedCredentials(String uri) {
    for (String address : uri.split(NEXT_ADDRESS)) {
      Matcher parts = ADDRESS.matcher(address);
      if (!parts.matches() || address.indexOf('@', parts.end(2)) < 0) {
        continue;
      }
      String hosts = parts.group(2).substring(parts.group(2).lastIndexOf('@') + 1);
      boolean socket = parts.group(1).endsWith("socket");
      String path = socket ? "" : parts.group(3);
      String query = PARAMETER.matcher(parts.group(4)).replaceAll("");
      if ((path + query + parts.group(5)).contains("@") || !HOSTS.matcher(hosts).matches()) {
        return true;
      }
      // The path of a socket follows the credentials. What looks like a host is a password then.
      if (socket && !hosts.isEmpty() && address.contains("@/")) {
        return true;
      }
    }
    return false;
  }

  private static int countSchemes(String uri) {
    int count = 0;
    int from = uri.indexOf(SCHEME_SEPARATOR);
    while (from >= 0) {
      count++;
      from = uri.indexOf(SCHEME_SEPARATOR, from + SCHEME_SEPARATOR.length());
    }
    return count;
  }

  /**
   * Index just after the credentials of the first node, which is where a node separator may appear.
   *
   * <p>Only the first node's authority is searched, which ends at the first {@code /} or {@code ?}
   * after the scheme, so an {@code @} in a path or query ({@code ?clientName=a@b}) is never taken
   * for the end of the credentials. Inside the authority the credentials end at the first
   * {@code @}, extended to a later {@code @} only while no comma lies between them: a host never
   * contains {@code @}, so {@code :p@ss@host} keeps {@code p@ss} as the password, while in {@code
   * :p@n1,u@n2} the comma separates the node {@code n1} from the node {@code u@n2}. A password that
   * contains an {@code @} followed by a comma is ambiguous and must be percent-encoded.
   */
  private static int authorityStart(String uri) {
    int scheme = uri.indexOf(SCHEME_SEPARATOR);
    int start = scheme >= 0 ? scheme + SCHEME_SEPARATOR.length() : 0;
    int end = start;
    while (end < uri.length() && uri.charAt(end) != '/' && uri.charAt(end) != '?') {
      end++;
    }
    int credentialsEnd = uri.indexOf('@', start);
    if (credentialsEnd < 0 || credentialsEnd >= end) {
      return start;
    }
    while (true) {
      int next = uri.indexOf('@', credentialsEnd + 1);
      if (next < 0 || next >= end) {
        break;
      }
      int comma = uri.indexOf(',', credentialsEnd + 1);
      if (comma >= 0 && comma < next) {
        break;
      }
      credentialsEnd = next;
    }
    return credentialsEnd + 1;
  }
}

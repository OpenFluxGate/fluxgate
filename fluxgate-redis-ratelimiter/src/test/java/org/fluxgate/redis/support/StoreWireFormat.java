package org.fluxgate.redis.support;

import java.util.List;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.fluxgate.redis.store.RedisTokenBucketStore;

/**
 * Calls the consume script the way {@link RedisTokenBucketStore} does.
 *
 * <p>The script accepts two argument layouts. The short one is easier to write in a test, but the
 * store never uses it: it always sends the metadata and fence keys, and the script does more on
 * that path. A test of the short layout alone therefore says nothing about production.
 */
public final class StoreWireFormat {

  private static final String UNPUBLISHED = "0";

  private StoreWireFormat() {}

  /**
   * Evaluates a call written in the short layout through the layout of the store.
   *
   * @param provider the connection to run on
   * @param script the consume script
   * @param buckets the bucket keys, one per band
   * @param args permits, TTL cap, five values per band and optionally the check-only flag
   * @return the result of the script
   */
  public static List<Long> eval(
      RedisConnectionProvider provider, String script, String[] buckets, String[] args) {
    int count = buckets.length;
    int bandArgs = 2 + 5 * count;
    String[] keys = new String[3 * count];
    String[] full = new String[4 + 6 * count];
    System.arraycopy(args, 0, full, 0, bandArgs);
    for (int i = 0; i < count; i++) {
      keys[i] = buckets[i];
      keys[count + i] = RedisTokenBucketStore.metadataKey(buckets[i]);
      keys[2 * count + i] = RedisTokenBucketStore.revisionKey(buckets[i]);
      full[bandArgs + i] = UNPUBLISHED;
    }
    full[full.length - 2] = args.length > bandArgs ? args[bandArgs] : "0";
    full[full.length - 1] = "FENCED";
    return provider.eval(script, keys, full);
  }
}

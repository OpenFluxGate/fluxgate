package org.fluxgate.redis.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.UnaryOperator;
import org.fluxgate.redis.connection.RedisConnectionProvider;

/**
 * Runs the production Lua scripts with one thing replaced: the clock, or the way commands are
 * issued.
 *
 * <p>The consume script takes its time from Redis {@code TIME}, so refill, window rollover and
 * calendar boundaries can normally only be tested by sleeping, or not at all. {@link
 * #withVirtualClock} keeps the script as it is and only makes it read the time from a key that the
 * test sets. {@link #countingCalls} counts the Redis commands one evaluation issues, which is exact
 * on every machine, unlike a benchmark.
 *
 * <p>Both wrap a {@link RedisConnectionProvider}, so the store and the limiter under test are the
 * real ones. The instrumented script has its own SHA and never replaces the production script in
 * the script cache.
 */
public final class InstrumentedScripts {

  private static final String CONSUME_SCRIPT_MARKER = "Multi-Band Rate Limiter";
  private static final String TIME_CALL = "redis.call('TIME')";
  private static final long MICROS_PER_SECOND = 1_000_000L;

  private InstrumentedScripts() {}

  /**
   * Returns a provider whose consume script reads the time from {@code clockKey} instead of Redis.
   *
   * <p>Keep the virtual time at or after the real time: a FIXED_WINDOW counter gets an absolute
   * expiry, and Redis deletes a key at once when that expiry is in the past.
   *
   * @param delegate the connection to run on
   * @param clockKey the key {@link #setClock} writes
   * @return the wrapped provider
   */
  public static RedisConnectionProvider withVirtualClock(
      RedisConnectionProvider delegate, String clockKey) {
    return wrap(
        delegate,
        script -> {
          int first = script.indexOf(TIME_CALL);
          if (first < 0 || script.indexOf(TIME_CALL, first + 1) >= 0) {
            throw new IllegalStateException(
                "The consume script must read the clock exactly once through "
                    + TIME_CALL
                    + "; update InstrumentedScripts if that changed on purpose");
          }
          return script.replace(TIME_CALL, "redis.call('HMGET', '" + clockKey + "', 's', 'us')");
        });
  }

  /**
   * Sets the virtual time the scripts of {@link #withVirtualClock} see.
   *
   * @param provider any connection to the same Redis
   * @param clockKey the clock key
   * @param epochMicros microseconds since the epoch
   */
  public static void setClock(RedisConnectionProvider provider, String clockKey, long epochMicros) {
    provider.<List<Long>>eval(
        "redis.call('HSET', KEYS[1], 's', ARGV[1], 'us', ARGV[2]) return {1}",
        new String[] {clockKey},
        new String[] {
          String.valueOf(epochMicros / MICROS_PER_SECOND),
          String.valueOf(epochMicros % MICROS_PER_SECOND)
        });
  }

  /**
   * Returns a provider whose consume script stores the number of commands it issued in {@code
   * counterKey}.
   *
   * @param delegate the connection to run on
   * @param counterKey the key that receives the count of the last evaluation
   * @return the wrapped provider
   */
  public static RedisConnectionProvider countingCalls(
      RedisConnectionProvider delegate, String counterKey) {
    return wrap(
        delegate,
        script ->
            "local real_redis, command_count = redis, 0\n"
                + "local redis = setmetatable({\n"
                + "  call = function(...) command_count = command_count + 1"
                + " return real_redis.call(...) end,\n"
                + "  pcall = function(...) command_count = command_count + 1"
                + " return real_redis.pcall(...) end\n"
                + "}, {__index = real_redis})\n"
                + "local function evaluate()\n"
                + script
                + "\nend\n"
                + "local result = evaluate()\n"
                + "real_redis.call('SET', '"
                + counterKey
                + "', command_count)\n"
                + "return result\n");
  }

  /**
   * Reads the count left by the last evaluation through {@link #countingCalls}.
   *
   * @param provider any connection to the same Redis
   * @param counterKey the counter key
   * @return the number of Redis commands the script issued
   */
  public static long commandCount(RedisConnectionProvider provider, String counterKey) {
    return provider
        .<List<Long>>eval(
            "return {tonumber(redis.call('GET', KEYS[1]))}",
            new String[] {counterKey},
            new String[0])
        .get(0);
  }

  private static RedisConnectionProvider wrap(
      RedisConnectionProvider delegate, UnaryOperator<String> instrument) {
    return (RedisConnectionProvider)
        Proxy.newProxyInstance(
            RedisConnectionProvider.class.getClassLoader(),
            new Class<?>[] {RedisConnectionProvider.class},
            (proxy, method, args) -> {
              boolean carriesScript =
                  "scriptLoad".equals(method.getName()) || "eval".equals(method.getName());
              if (carriesScript && ((String) args[0]).contains(CONSUME_SCRIPT_MARKER)) {
                args[0] = instrument.apply((String) args[0]);
              }
              try {
                return method.invoke(delegate, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            });
  }
}

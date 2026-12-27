package org.fluxgate.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.bson.Document;
import org.fluxgate.adapter.mongo.converter.RateLimitRuleMongoConverter;
import org.fluxgate.adapter.mongo.model.RateLimitRuleDocument;
import org.fluxgate.adapter.mongo.repository.MongoRateLimitRuleRepository;
import org.fluxgate.adapter.mongo.rule.MongoRuleSetProvider;
import org.fluxgate.core.config.LimitScope;
import org.fluxgate.core.config.OnLimitExceedPolicy;
import org.fluxgate.core.config.RateLimitBand;
import org.fluxgate.core.config.RateLimitRule;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.key.LimitScopeKeyResolver;
import org.fluxgate.core.ratelimiter.RateLimitResult;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.integration.support.MongoContainerSupport;
import org.fluxgate.integration.support.RedisContainerSupport;
import org.fluxgate.redis.RedisRateLimiter;
import org.fluxgate.redis.config.RedisRateLimiterConfig;
import org.fluxgate.redis.connection.RedisConnectionProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Concurrency test for FluxGate rate limiting with MongoDB rules and Redis buckets.
 *
 * <p>This test uses: - MongoDB to store and load rate limit rules - Redis as the runtime token
 * bucket storage - RedisRateLimiter as the RateLimiter implementation
 *
 * <p>The MongoDB and Redis targets come from {@link MongoContainerSupport} and {@link
 * RedisContainerSupport}: supplied {@code FLUXGATE_MONGO_URI} / {@code FLUXGATE_REDIS_URI},
 * Testcontainers, or the test is skipped. The rule set ids carry a run id so Redis buckets are
 * never inherited from an earlier run, and only those keys are deleted afterwards.
 */
class MongoRedisRateLimitIntegrationTest {

  // ========================================================================
  // Configuration (resolved by the container support classes)
  // ========================================================================

  /** Makes every rule set id - and therefore every Redis bucket key - unique to this JVM run. */
  private static final String RUN_ID = RedisContainerSupport.newRunId();

  // ========================================================================
  // Components
  // ========================================================================

  // MongoDB
  private MongoClient mongoClient;
  private MongoDatabase mongoDatabase;
  private MongoCollection<Document> ruleCollection;
  private MongoRateLimitRuleRepository ruleRepository;
  private MongoRuleSetProvider ruleSetProvider;

  // Redis
  private RedisRateLimiterConfig redisConfig;
  private RedisConnectionProvider connectionProvider;
  private RedisRateLimiter redisRateLimiter;

  // ========================================================================
  // Setup & Teardown
  // ========================================================================

  @BeforeEach
  void setUp() throws IOException {
    System.out.println("\n" + "=".repeat(70));
    System.out.println("SETUP: Initializing MongoDB and Redis connections");
    System.out.println("=".repeat(70));

    // 1. Connect to MongoDB
    mongoClient = MongoClients.create(MongoContainerSupport.mongoUri());
    mongoDatabase = mongoClient.getDatabase(MongoContainerSupport.databaseName());

    // A collection of this test's own, so a shared MongoDB keeps its data
    ruleCollection =
        mongoDatabase.getCollection(MongoContainerSupport.uniqueCollectionName("rate_limit_rules"));
    System.out.println(
        "[MongoDB] Using collection: " + ruleCollection.getNamespace().getCollectionName());

    // Create repository and provider
    ruleRepository = new MongoRateLimitRuleRepository(ruleCollection);

    // KeyResolver: uses LimitScopeKeyResolver for scope-based key resolution
    ruleSetProvider = new MongoRuleSetProvider(ruleRepository, new LimitScopeKeyResolver());

    System.out.println("[MongoDB] Connected successfully");

    // 2. Connect to Redis
    redisConfig = new RedisRateLimiterConfig(RedisContainerSupport.redisUri());
    connectionProvider = redisConfig.getConnectionProvider();
    redisRateLimiter = new RedisRateLimiter(redisConfig.getTokenBucketStore());

    // Clean state: this run's own keys only - never flushdb, the target may be shared
    RedisContainerSupport.deleteKeys(connectionProvider, runKeyPattern());

    System.out.println("[Redis] Connected successfully");

    System.out.println("\n" + "-".repeat(70));
    System.out.println("SETUP COMPLETE");
    System.out.println("-".repeat(70) + "\n");
  }

  @AfterEach
  void tearDown() {
    System.out.println("\n" + "=".repeat(70));
    System.out.println("TEARDOWN: Closing connections");
    System.out.println("=".repeat(70));

    if (redisConfig != null) {
      RedisContainerSupport.deleteKeys(connectionProvider, runKeyPattern());
      redisConfig.close();
      System.out.println("[Redis] Connection closed");
    }

    if (ruleCollection != null) {
      ruleCollection.drop();
      System.out.println("[MongoDB] Test collection dropped");
    }

    if (mongoClient != null) {
      mongoClient.close();
      System.out.println("[MongoDB] Connection closed");
    }

    System.out.println("TEARDOWN COMPLETE\n");
  }

  /** Matches only the FluxGate keys this JVM run created. */
  private static String runKeyPattern() {
    return RedisContainerSupport.KEY_PREFIX + "*" + RUN_ID + "*";
  }

  // ========================================================================
  // Test: Concurrency Stress Test
  // ========================================================================

  @Test
  @DisplayName("Concurrency: 20 threads x 50 requests = 1000 total, exactly 100 allowed")
  void shouldEnforceRateLimitUnderConcurrentLoad() throws InterruptedException {
    System.out.println("=".repeat(70));
    System.out.println("TEST: Concurrency Stress Test");
    System.out.println("  - Threads: 20");
    System.out.println("  - Requests per thread: 50");
    System.out.println("  - Total requests: 1000");
    System.out.println("  - Expected allowed: 100");
    System.out.println("  - Expected rejected: 900");
    System.out.println("=".repeat(70));

    // Configuration
    final int THREAD_COUNT = 20;
    final int REQUESTS_PER_THREAD = 50;
    final int TOTAL_REQUESTS = THREAD_COUNT * REQUESTS_PER_THREAD;
    final int CAPACITY = 100;
    final String CONCURRENCY_TEST_IP = "203.0.113.20";
    final String CONCURRENCY_RULE_SET_ID = "concurrency-stress-test-" + RUN_ID;
    final String CONCURRENCY_RULE_ID = "concurrency-per-ip-100";

    // ====================================================================
    // STEP 1: Insert rule into MongoDB
    // ====================================================================
    System.out.println("\n[STEP 1] Inserting rate limit rule into MongoDB...");

    // A day long window refills one token every 864 s, so nothing comes back while the threads run
    // and exactly the capacity may pass. MongoRedisIsolationAndKeysIntegrationTest covers the
    // sequential 100 allowed, 101st rejected flow.
    RateLimitBand band =
        RateLimitBand.builder(Duration.ofDays(1), CAPACITY).label("100-per-day").build();

    RateLimitRule rule =
        RateLimitRule.builder(CONCURRENCY_RULE_ID)
            .name("Concurrency Test: 100/day per IP")
            .enabled(true)
            .scope(LimitScope.PER_IP)
            .keyStrategyId("ip")
            .onLimitExceedPolicy(OnLimitExceedPolicy.REJECT_REQUEST)
            .addBand(band)
            .ruleSetId(CONCURRENCY_RULE_SET_ID)
            .build();

    RateLimitRuleDocument ruleDocument = RateLimitRuleMongoConverter.toDto(rule);
    ruleRepository.upsert(ruleDocument);

    System.out.println("  [OK] Rule inserted: " + CONCURRENCY_RULE_ID);

    // ====================================================================
    // STEP 2: Load rule set
    // ====================================================================
    System.out.println("\n[STEP 2] Loading rule set from MongoDB...");

    Optional<RateLimitRuleSet> ruleSetOpt = ruleSetProvider.findById(CONCURRENCY_RULE_SET_ID);
    assertTrue(ruleSetOpt.isPresent(), "RuleSet should be found");

    RateLimitRuleSet ruleSet = ruleSetOpt.get();
    System.out.println("  [OK] RuleSet loaded: " + ruleSet.getId());

    // ====================================================================
    // STEP 3: Prepare RequestContext (same IP for all threads)
    // ====================================================================
    System.out.println("\n[STEP 3] Creating RequestContext...");

    RequestContext context =
        RequestContext.builder()
            .clientIp(CONCURRENCY_TEST_IP)
            .endpoint("/api/stress-test")
            .method("GET")
            .build();

    System.out.println("  Client IP: " + CONCURRENCY_TEST_IP);
    System.out.println("  [OK] RequestContext created");

    // ====================================================================
    // STEP 4: Spawn threads and send concurrent requests
    // ====================================================================
    System.out.println("\n[STEP 4] Spawning " + THREAD_COUNT + " threads...");
    System.out.println("-".repeat(50));

    // Atomic counters for thread-safe counting
    AtomicInteger allowedCount = new AtomicInteger(0);
    AtomicInteger rejectedCount = new AtomicInteger(0);

    // Use CountDownLatch to start all threads at the same time
    CountDownLatch startLatch = new CountDownLatch(1);
    CountDownLatch doneLatch = new CountDownLatch(THREAD_COUNT);

    // Track per-thread results for debugging
    List<AtomicInteger> perThreadAllowed = new ArrayList<>();
    List<AtomicInteger> perThreadRejected = new ArrayList<>();
    for (int i = 0; i < THREAD_COUNT; i++) {
      perThreadAllowed.add(new AtomicInteger(0));
      perThreadRejected.add(new AtomicInteger(0));
    }

    // Create thread pool
    ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);

    // Submit tasks
    for (int t = 0; t < THREAD_COUNT; t++) {
      final int threadId = t;
      executor.submit(
          () -> {
            try {
              // Wait for start signal (ensures all threads start together)
              startLatch.await();

              for (int r = 0; r < REQUESTS_PER_THREAD; r++) {
                RateLimitResult result = redisRateLimiter.tryConsume(context, ruleSet, 1);

                if (result.isAllowed()) {
                  allowedCount.incrementAndGet();
                  perThreadAllowed.get(threadId).incrementAndGet();
                } else {
                  rejectedCount.incrementAndGet();
                  perThreadRejected.get(threadId).incrementAndGet();
                }
              }
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            } finally {
              doneLatch.countDown();
            }
          });
    }

    // Start all threads simultaneously
    long startTime = System.currentTimeMillis();
    System.out.println("  Starting all threads NOW!");
    startLatch.countDown();

    // Wait for all threads to complete (with timeout)
    boolean completed = doneLatch.await(60, TimeUnit.SECONDS);
    long elapsed = System.currentTimeMillis() - startTime;

    assertTrue(completed, "All threads should complete within timeout");

    // Shutdown executor
    executor.shutdown();
    executor.awaitTermination(5, TimeUnit.SECONDS);

    System.out.println("  [OK] All threads completed in " + elapsed + " ms");
    System.out.println("-".repeat(50));

    // ====================================================================
    // STEP 5: Print per-thread breakdown
    // ====================================================================
    System.out.println("\n[STEP 5] Per-thread breakdown:");
    System.out.println("-".repeat(50));

    for (int t = 0; t < THREAD_COUNT; t++) {
      System.out.printf(
          "  Thread #%2d: allowed=%2d, rejected=%2d%n",
          t, perThreadAllowed.get(t).get(), perThreadRejected.get(t).get());
    }

    System.out.println("-".repeat(50));

    // ====================================================================
    // STEP 6: Verify results
    // ====================================================================
    System.out.println("\n[STEP 6] Verifying results...");
    System.out.println("-".repeat(50));

    int totalAllowed = allowedCount.get();
    int totalRejected = rejectedCount.get();
    int totalProcessed = totalAllowed + totalRejected;

    System.out.println("  Total requests processed: " + totalProcessed);
    System.out.println("  Allowed: " + totalAllowed);
    System.out.println("  Rejected: " + totalRejected);
    System.out.println("-".repeat(50));

    // Assertions
    assertEquals(
        TOTAL_REQUESTS, totalProcessed, "Total processed should equal total requests sent");

    assertEquals(
        CAPACITY,
        totalAllowed,
        "Exactly " + CAPACITY + " requests should be allowed (capacity limit)");

    assertEquals(
        TOTAL_REQUESTS - CAPACITY, totalRejected, "Rejected count should be (total - capacity)");

    // ====================================================================
    // SUCCESS
    // ====================================================================
    System.out.println("\n" + "=".repeat(70));
    System.out.println("TEST PASSED: Concurrency Stress Test!");
    System.out.printf(
        "  allowed=%d, rejected=%d (total=%d)%n", totalAllowed, totalRejected, totalProcessed);
    System.out.println("  - Redis Lua script correctly handles concurrent access");
    System.out.println("  - Token bucket atomicity verified under load");
    System.out.println("  - Throughput: " + (TOTAL_REQUESTS * 1000 / elapsed) + " req/sec");
    System.out.println("=".repeat(70) + "\n");
  }
}

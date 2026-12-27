package consumer;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.fluxgate.spring.annotation.EnableFluxgateAspect;
import org.fluxgate.spring.annotation.EnableFluxgateFilter;
import org.fluxgate.spring.annotation.RateLimit;
import org.fluxgate.spring.handler.RedisConnectionState;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@SpringBootConfiguration(proxyBeanMethods = false)
@EnableAutoConfiguration
class BootConfig {}

public class Consumer {
  @Configuration(proxyBeanMethods = false)
  @EnableFluxgateFilter(ruleSetId = "filter", includePatterns = {"/filter", "/*/start"})
  static class FilterConfig {}

  @Configuration(proxyBeanMethods = false)
  @EnableFluxgateAspect
  static class AspectConfig {}

  @RestController
  static class Routes {
    @GetMapping("/filter")
    public String filtered() { return "ok"; }

    @GetMapping("/{language}/start")
    public String start(@PathVariable("language") String language) { return "ok"; }

    @GetMapping("/aspect")
    @RateLimit(ruleSetId = "aspect", throwOnReject = true)
    public String annotated() { return "ok"; }
  }

  @Configuration(proxyBeanMethods = false)
  static class MemoryHealth {
    @Bean
    MutableState state() { return new MutableState(); }
  }

  static class MutableState implements RedisConnectionState {
    volatile boolean ready = true;
    public boolean isReady() { return ready; }
    public String getLastErrorMessage() { return null; }
    public int getFailedAttempts() { return ready ? 0 : 1; }
  }

  private final ConfigurableApplicationContext context;
  private final String url;
  private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

  Consumer(ConfigurableApplicationContext context) {
    this.context = context;
    this.url = "http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port");
  }

  public static void main(String[] args) throws Exception {
    String mode = System.getProperty("probe.mode", "memory");
    List<Class<?>> sources = new ArrayList<>(List.of(BootConfig.class, Routes.class));
    if (!mode.equals("off")) sources.add(FilterConfig.class);
    if (mode.equals("aspect")) sources.add(AspectConfig.class);
    if (!usesRedis(mode)) sources.add(MemoryHealth.class);
    try (ConfigurableApplicationContext ctx = SpringApplication.run(sources.toArray(new Class<?>[0]), args)) {
      Consumer probe = new Consumer(ctx);
      probe.verify(mode);
      System.out.printf("PASS boot=%s spring=%s java=%s mode=%s%n", SpringBootVersion.getVersion(),
          org.springframework.core.SpringVersion.getVersion(), Runtime.version(), mode);
    }
  }

  static boolean usesRedis(String mode) {
    return mode.equals("redis-down") || mode.equals("cluster-down") || mode.equals("fallback")
        || mode.equals("backends") || mode.equals("shared") || mode.equals("cluster");
  }

  private void verify(String mode) throws Exception {
    boolean filter = !mode.equals("off");
    require(context.containsBean("fluxgateRateLimitFilter") == filter, "filter registration");
    require(context.containsBean("rateLimitAspect") == mode.equals("aspect"), "aspect registration");
    if (mode.equals("off")) {
      expect("/filter", 200, "ok");
      expect("/filter", 200, "ok");
      expect("/actuator/health/fluxgate", 404, null);
      require(!context.containsBean("fluxgateMetrics") && !context.containsBean("fluxgateHealthIndicator"), "disabled observability");
      return;
    }

    require(context.getBean("fluxgateRateLimitFilterRegistration", FilterRegistrationBean.class).getOrder() == 19, "bound filter order");
    if (mode.equals("redis-down") || mode.equals("cluster-down")) {
      expect("/filter", 503, "unavailable-503");
      expect("/actuator/health/fluxgate", 503, "\"status\":\"DEGRADED\"");
      return;
    }
    if (mode.equals("fallback")) {
      expect("/filter", 200, "ok");
      limited("/filter");
      expect("/actuator/health/fluxgate", 503, "\"status\":\"DEGRADED\"");
      return;
    }
    if (mode.equals("context")) {
      // The limit has one permit, so every other spelling that reaches the endpoint must be refused.
      expect("/shop/filter", 200, "ok");
      for (String path : List.of("/shop/filter", "/shop;x/filter", "/shop;jsessionid=1/filter", "/%73hop/filter",
          "/.//shop/filter", "/x//../shop/filter", "/x;y/../shop/filter", "/shop/../shop;x/filter",
          "/shop/en/start", "/shop/./start", "/shop/.;x/start", "/x/..;y/shop/./start")) {
        limited(path);
      }
      return;
    }
    if (usesRedis(mode)) {
      long until = System.nanoTime() + Duration.ofSeconds(12).toNanos();
      RedisConnectionState state = context.getBean(RedisConnectionState.class);
      while (!state.isReady() && System.nanoTime() < until) Thread.sleep(25);
      require(state.isReady(), "Redis ready");
      require(context.containsBean("fluxgateMongoDatabase"), "Mongo adapter registered");
    }
    if (mode.equals("shared")) {
      limited("/filter");
      return;
    }
    if (!usesRedis(mode)) {
      require(!context.containsBean("fluxgateRedisConfig") && !context.containsBean("fluxgateMongoDatabase"), "disabled adapters");
    }

    expect("/actuator/health/fluxgate", 200, "\"status\":\"UP\"");
    MeterRegistry registry = context.getBean(MeterRegistry.class);
    double allowed = count(registry, "allowed");
    double rejected = count(registry, "rejected");
    expect("/filter", 200, "ok");
    limited("/filter");
    require(count(registry, "allowed") == allowed + 1 && count(registry, "rejected") == rejected + 1, "allow/deny counters");
    expect("/aspect", 200, "ok");
    if (mode.equals("aspect")) limited("/aspect");
    else expect("/aspect", 200, "ok");

    if (!usesRedis(mode)) {
      context.getBean(MutableState.class).ready = false;
      int expectedStatus = Integer.getInteger("probe.degraded", 503);
      expect("/actuator/health/fluxgate", expectedStatus, "\"status\":\"DEGRADED\"");
    }
  }

  private double count(MeterRegistry registry, String result) {
    return registry.find("fluxgate.requests").tag("result", result).counters().stream()
        .mapToDouble(Counter::count).sum();
  }

  private void limited(String path) throws Exception {
    HttpResponse<String> reply = expect(path, 429, "decision-429");
    require(Long.parseLong(reply.headers().firstValue("Retry-After").orElse("0")) > 0, "Retry-After");
  }

  private HttpResponse<String> expect(String path, int code, String body) throws Exception {
    HttpRequest request = HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(15)).GET().build();
    HttpResponse<String> reply = http.send(request, HttpResponse.BodyHandlers.ofString());
    require(reply.statusCode() == code && (body == null || reply.body().contains(body)),
        path + " expected " + code + " " + body + ", received " + reply.statusCode() + " " + reply.body());
    return reply;
  }

  static void require(boolean condition, String what) {
    if (!condition) throw new AssertionError(what);
  }
}

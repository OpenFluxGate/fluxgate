import java.util.Optional;
import org.fluxgate.core.ratelimiter.RateLimiter;
import org.fluxgate.core.ratelimiter.impl.bucket4j.Bucket4jRateLimiter;
import org.fluxgate.core.spi.RateLimitRuleSetProvider;
import org.fluxgate.spring.properties.FluxgateProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;

@EnableAutoConfiguration
public class Minimal {
  @Bean
  RateLimiter myLimiter() { return new Bucket4jRateLimiter(); }

  @Bean
  RateLimitRuleSetProvider myRules() { return id -> Optional.empty(); }

  public static void main(String[] args) throws Exception {
    try (var context = SpringApplication.run(Minimal.class, args)) {
      for (String type : new String[]{"org.springframework.web.servlet.DispatcherServlet",
          "jakarta.servlet.Filter", "org.aspectj.lang.JoinPoint", "com.mongodb.client.MongoClient",
          "io.lettuce.core.RedisClient", "io.micrometer.core.instrument.MeterRegistry",
          "org.springframework.boot.health.contributor.Health", "org.springframework.security.core.Authentication"}) {
        try {
          Class.forName(type);
          throw new AssertionError("Unexpected optional type " + type);
        } catch (ClassNotFoundException expected) { }
      }
      if (context.getBeansOfType(RateLimiter.class).size() != 1 ||
          context.getBean(RateLimiter.class) != context.getBean("myLimiter") ||
          context.getBeansOfType(RateLimitRuleSetProvider.class).size() != 1 ||
          context.getBean(RateLimitRuleSetProvider.class) != context.getBean("myRules") ||
          context.getBean(FluxgateProperties.class).getRatelimit().getFilterOrder() != 19 ||
          context.containsBean("fluxgateMetrics") || context.containsBean("fluxgateHealthIndicator") ||
          context.containsBean("fluxgateRateLimitFilter")) throw new AssertionError("Minimal application context");
      System.out.println("PASS minimal boot=" + org.springframework.boot.SpringBootVersion.getVersion()
          + " java=" + Runtime.version() + " userLimiter=1 userProvider=1 filterOrder=19");
    }
  }
}

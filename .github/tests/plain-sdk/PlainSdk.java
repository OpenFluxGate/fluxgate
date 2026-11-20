
import java.time.Duration;
import java.util.List;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.fluxgate.core.config.*;
import org.fluxgate.core.context.RequestContext;
import org.fluxgate.core.key.RateLimitKey;
import org.fluxgate.core.ratelimiter.RateLimitRuleSet;
import org.fluxgate.core.ratelimiter.impl.bucket4j.Bucket4jRateLimiter;
import org.fluxgate.control.notify.*;
public class PlainSdk {
  public static void main(String[] args) throws Exception {
    var limit = new Bucket4jRateLimiter();
    var rule = RateLimitRule.builder("rule").scope(LimitScope.GLOBAL).onLimitExceedPolicy(OnLimitExceedPolicy.REJECT_REQUEST)
        .addBand(RateLimitBand.builder(Duration.ofHours(1), 1).build()).build();
    var rules = RateLimitRuleSet.builder("plain").rules(List.of(rule)).keyResolver((ctx, evaluatedRule) -> RateLimitKey.of("tiny")).build();
    var context = RequestContext.builder().endpoint("/probe").method("GET").build();
    boolean allowed = limit.tryConsume(context, rules, 1L).isAllowed();
    boolean limited = !limit.tryConsume(context, rules, 1L).isAllowed();
    var notifier = new RedisRuleChangeNotifier("redis://127.0.0.1:1", "plain");
    notifier.close();
    var mapper = new ObjectMapper();
    var roundTrip = mapper.readValue(mapper.writeValueAsBytes(RuleChangeMessage.forRuleSet("plain", "fixture")), RuleChangeMessage.class);
    boolean message = roundTrip.getVersion() == 2 && "plain".equals(roundTrip.getRuleSetId());
    if (!(allowed && limited && message)) throw new AssertionError();
    System.out.println("JDK=" + Runtime.version() + " allowed=" + allowed + " limited=" + limited + " schema=" + roundTrip.getVersion() + " notifierClosed=true");
  }
}

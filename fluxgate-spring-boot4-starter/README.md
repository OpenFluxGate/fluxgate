# FluxGate starter for Spring Boot 4

Use `io.github.openfluxgate:fluxgate-spring-boot4-starter` with an embedded Servlet application. The starter compiles against Spring Boot 4.0.10, Spring Framework 7.0.11 and Servlet 6.1 with Java 17. Its independent application tests cover Boot 4.0.10, 4.1.3 and 4.2.0 on JDK 17, 21 and 25. The publishing build uses JDK 21. [Korean guide](README.ko.md)

Import your application's Boot BOM (for example `org.springframework.boot:spring-boot-dependencies:4.2.0`) or use the corresponding Boot parent. Install the local FluxGate development version first with `./mvnw -pl fluxgate-spring-boot4-starter -am install -DskipTests`. Then add these application dependencies.

```xml
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-spring-boot4-starter</artifactId>
    <version>0.7.0-SNAPSHOT</version>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-webmvc</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
```

Annotate a configuration class with `@EnableFluxgateFilter(ruleSetId = "api", includePatterns = "/api/**")`. Configure one token per minute as follows. With the same bucket, the first request succeeds and the second returns 429 with `Retry-After`.

```yaml
fluxgate:
  ratelimit:
    mode: IN_MEMORY
    rule-sets:
      - id: api
        rules:
          - id: all
            scope: GLOBAL
            bands:
              - capacity: 1
                window: 1m
```

| Feature | Application dependency or setting |
|---|---|
| Memory limiter | The starter and a rule set. Each JVM owns its buckets. |
| Servlet filter | `spring-boot-starter-webmvc` and `@EnableFluxgateFilter` |
| Method limits | `spring-boot-starter-aspectj`, `@EnableFluxgateAspect` and `@RateLimit`. Spring MVC maps limit exceptions to 429 or 503. |
| Health and metrics | `spring-boot-starter-actuator`. The FluxGate health component reports `DEGRADED` as HTTP 503 by default. An application's `management.endpoint.health.status.http-mapping.degraded` takes precedence. `/actuator/health/fluxgate` answers 404 until `management.endpoint.health.show-components` is `always`. The `fluxgate.requests` counter carries `result=allowed` or `rejected`. |
| Shared Redis buckets | Add `io.github.openfluxgate:fluxgate-redis-ratelimiter` as an application dependency at the same FluxGate version. Set `fluxgate.redis.enabled=true`, `fluxgate.redis.uri` and `fluxgate.ratelimit.mode=REDIS`. Boot 4.1 and 4.2 bring Lettuce 7, which the Redis module supports from 0.7.0 on. |
| Mongo rule storage | Add `io.github.openfluxgate:fluxgate-mongo-adapter` as an application dependency at the same version and set `fluxgate.mongo.enabled=true`, `uri` and `database` under `fluxgate.mongo`. |
| Signed reload | The Boot 4 Redis pub/sub reader uses Jackson 3. Existing Control Support senders can keep their Jackson 2 message writer, channel and signing key. |

Do not mark the Redis and MongoDB modules as `<optional>` in your POM. The Maven plugin of Boot 4 leaves optional dependencies out of the executable JAR.

When migrating from Boot 3, replace the starter coordinate. If you use `@RateLimit`, also replace `spring-boot-starter-aop` with `spring-boot-starter-aspectj`, its new name in Boot 4. Remove `mongodb-driver-sync` if you declared it with a version of its own, because Boot 4 does not start with an older driver. Each starter supplies the same public `org.fluxgate.spring.annotation` types. Keep the application's chosen Boot BOM in charge of its runtime versions. Control Support's optional Spring integration and the separate Envoy service retain their existing Boot 3 baseline.

[Filter, aspect and property reference](../fluxgate-spring-boot3-starter/README.md) · [Test application](../.github/tests/starter-consumer/) · [Spring Boot 4 migration guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide) · [Boot 4.0.10 BOM](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.0.10/spring-boot-dependencies-4.0.10.pom)

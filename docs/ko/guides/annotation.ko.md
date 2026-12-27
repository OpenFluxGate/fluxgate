# @RateLimit 애노테이션 가이드

`@RateLimit` 애노테이션은 Spring AOP를 사용해 개별 메서드나 클래스에 Rate Limiting을 적용합니다.
비용이 많이 드는 내보내기 엔드포인트에는 더 엄격한 제한을 두고, 일반 조회에는 기본 제한을 유지하는
등 **메서드 단위** 제어가 필요할 때 적합합니다. URL 패턴에 걸리는 모든 요청에 일괄 제한을 걸고
싶다면 서블릿 필터(`@EnableFluxgateFilter`)를 사용하세요.

## 목차

- [Aspect 활성화](#aspect-활성화)
- [애노테이션 속성](#애노테이션-속성)
- [예제](#예제)
- [거부 처리: `throwOnReject`와 `@RestControllerAdvice`](#거부-처리)
- [웹 요청 밖에서 사용 (스케줄 작업, 메시지 리스너)](#웹-요청-밖에서-사용)
- [필터 vs. Aspect 선택 기준](#필터-vs-aspect)

---

## Aspect 활성화

메인 애플리케이션 클래스나 `@Configuration` 클래스에 `@EnableFluxgateAspect`를 추가합니다:

```java
@SpringBootApplication
@EnableFluxgateAspect
public class MyApplication {
    public static void main(String[] args) {
        SpringApplication.run(MyApplication.class, args);
    }
}
```

`@EnableFluxgateAspect`는 `FluxgateAopAutoConfiguration`을 임포트하며, `RateLimitAspect` 빈을
등록합니다. Aspect는 `@RateLimit`이 붙은 모든 메서드를 가로채어 메서드 실행 전에 설정된 규칙을
적용합니다. 서블릿 애플리케이션에서는 `FluxgateAopExceptionHandlerAutoConfiguration` 자동 구성이
`RateLimitExceededExceptionHandler`도 등록하며, 거부 예외가 발생하면 429나 503으로 응답합니다.

같은 클래스에 `@EnableFluxgateFilter`와 `@EnableFluxgateAspect`를 함께 사용하면 일괄 HTTP 필터와
메서드별 오버라이드를 조합할 수 있습니다.

**사전 요구사항** — AspectJ, 그리고 필터가 쓰는 것과 같은 자동 설정 빈이 필요합니다:
- 클래스패스의 AspectJ: Spring Boot 2.7과 3.5에서는 `spring-boot-starter-aop`, Spring Boot 4에서는
  `spring-boot-starter-aspectj`를 추가합니다(그룹 `org.springframework.boot`). 없어도 애플리케이션은
  시작하지만 `@RateLimit`은 아무것도 제한하지 않으며, 기동할 때 오류 로그가 남습니다
- 서블릿 클래스. Spring MVC 애플리케이션에는 이미 있습니다. 그 밖의 애플리케이션에서는
  [웹 요청 밖에서 사용](#웹-요청-밖에서-사용)에 적힌 대로 추가합니다
- `FluxgateRateLimitHandler` 빈 (`RateLimiter` + `RateLimitRuleSetProvider` 존재 시 자동 등록)
- 선택적으로 요청 컨텍스트 보강을 위한 `RequestContextCustomizer` 빈

---

## 애노테이션 속성

### `ruleSetId` (String, 기본값 `""`)

적용할 룰셋의 ID. 빈 값이면 `fluxgate.ratelimit.default-rule-set-id`를 사용합니다.

```java
@RateLimit(ruleSetId = "export-rules")
@GetMapping("/api/export")
public ResponseEntity<byte[]> export() { ... }
```

### `permits` (long, 기본값 `1`)

이 호출이 소비할 토큰 수. `1` 미만 값은 `1`로 처리됩니다.

비용이 많이 드는 작업의 경우 단일 호출을 여러 건으로 계산하도록 `1`보다 큰 값을 사용합니다:

```java
@RateLimit(ruleSetId = "api-rules", permits = 10)
@PostMapping("/api/bulk-export")
public ResponseEntity<byte[]> bulkExport() { ... }
```

설정된 `FluxgateRateLimitHandler`가 가중 permits를 지원해야 합니다. 기본
`EngineBackedRateLimitHandler`는 `permits > 1`일 때만 3인수 `tryConsume` 오버로드를 호출합니다.
핸들러가 해당 오버로드를 오버라이드하지 않으면 `UnsupportedOperationException`이 발생합니다.

### `waitForRefill` (boolean, 기본값 `false`)

`true`이면 거부된 요청이 즉시 실패하는 대신 `maxWaitTimeMs` 밀리초까지 토큰이 보충되길 기다립니다
(스레드 차단).

> **대기는 워커 스레드를 붙잡습니다.** Aspect는 호출을 컨테이너에 돌려줄 수 없고, 필터도 일부러
> Servlet async를 쓰지 않습니다(`ASYNC` 재디스패치는 FluxGate 뒤에 등록된 필터를 건너뜁니다).
> 대기 중인 요청은 대기 시간 내내 스레드 하나를 점유하며, 상한은 `max-wait-time-ms`와
> `max-concurrent-waits`뿐입니다. 기본 동작 — `429`와 `Retry-After`로 거부하고 클라이언트가
> 백오프 — 을 권장하며, 대기를 켠다면 짧게 유지하세요. 논블로킹 대기는 리액티브(WebFlux) 영역입니다.

`fluxgate.ratelimit.wait-for-refill.enabled` 프로퍼티를 명시적으로 `false`로 두지 않는 한 대기합니다. 이
프로퍼티를 `true`로 두면, `waitForRefill`을 지정하지 않은 메서드도 규칙의 `onLimitExceedPolicy`가
`WAIT_FOR_REFILL`일 때 대기합니다.

```java
@RateLimit(ruleSetId = "premium-rules", waitForRefill = true, maxWaitTimeMs = 3000)
@PostMapping("/api/submit")
public Response submit(@RequestParam String userId) { ... }
```

### `maxWaitTimeMs` (long, 기본값 `5000`)

스레드가 대기할 최대 시간(밀리초)입니다. `waitForRefill = true`로 대기할 때와 규칙의 `WAIT_FOR_REFILL`
정책으로 대기할 때 모두 적용됩니다. `fluxgate.ratelimit.wait-for-refill.max-wait-time-ms` 프로퍼티(기본값 `5000`)가 전역
상한이며, 실제 한도는 둘 중 **작은 값**입니다. 애노테이션은 대기를 줄일 수만 있고 늘릴 수는 없습니다.

### `throwOnReject` (boolean, 기본값 `false`)

`false`(기본값)이면 Aspect가 필터와 동일한 `RateLimitResponseWriter`를 사용해 HTTP 429 응답을
직접 작성합니다. `true`이면 `RateLimitExceededException`을 던져서 `@ControllerAdvice`가 애플리케이션
자체 형식으로 오류를 렌더링하게 합니다.

Aspect가 응답을 직접 작성하는 것은 애노테이션이 붙은 메서드가 Spring MVC 요청 핸들러일 때뿐입니다.
컨트롤러가 호출하는 서비스 메서드, `@Scheduled` 메서드, 메시지 리스너에서는 이 플래그와 무관하게 항상
예외를 던집니다. [웹 요청 밖에서 사용](#웹-요청-밖에서-사용)을 참고하세요.

### `maxConcurrentWaits` (int, 기본값 `100`) — deprecated

**0.4.0 이후 무시됩니다.** 호출별 세마포어는 아무것도 제한하지 않았으므로, 대기 허가는 이제 HTTP 필터와
Aspect가 함께 쓰는 애플리케이션 전역 `FluxgateWaitPermits` 빈 하나입니다. 대신 `fluxgate.ratelimit.wait-for-refill.max-concurrent-waits`를
설정하세요.

---

## 예제

### 컨트롤러 메서드에 IP 기반 제한

```java
@RestController
public class ApiController {

    @RateLimit(ruleSetId = "api-rules")
    @GetMapping("/api/search")
    public List<Result> search(@RequestParam String query) {
        return searchService.search(query);
    }
}
```

### 클래스 레벨 애노테이션 (모든 public 메서드가 제한 공유)

```java
@RestController
@RateLimit(ruleSetId = "admin-rules")
@RequestMapping("/admin")
public class AdminController {

    @GetMapping("/users")
    public List<User> listUsers() { ... }   // rate-limited

    @PostMapping("/users")
    public User createUser(@RequestBody UserDto dto) { ... }  // rate-limited
}
```

### 비용 많은 작업에 가중 permits

```java
@RestController
public class ReportController {

    // 단일 내보내기가 쿼터 상 일반 요청 10건으로 계산
    @RateLimit(ruleSetId = "api-rules", permits = 10)
    @GetMapping("/api/report/full")
    public ResponseEntity<byte[]> fullReport() { ... }
}
```

---

## 거부 처리

### 기본 동작 (`throwOnReject = false`)

Aspect가 RFC 9457 problem body와 표준 Rate Limit 헤더를 서블릿 응답에 직접 기록합니다 — 필터와
동일한 형식:

```
HTTP/1.1 429
X-RateLimit-Limit: 100
X-RateLimit-Remaining: 0
X-RateLimit-Reset: <epoch-seconds>
RateLimit-Limit: 100
RateLimit-Remaining: 0
RateLimit-Reset: 30
RateLimit-Policy: 100;w=60
Retry-After: 30
Content-Type: application/problem+json;charset=UTF-8

{"type":"about:blank","title":"Too Many Requests","status":429,
 "detail":"Rate limit exceeded, retry after 30 seconds","retryAfterMillis":30000}
```

### 커스텀 오류 형식 (`throwOnReject = true`)

애노테이션에 `throwOnReject = true`를 추가하고 `RateLimitExceededException`을 잡는
`@RestControllerAdvice`를 등록하세요. 아래 예제는
`fluxgate-samples/fluxgate-sample-standalone-java21`에서 가져온 것입니다:

```java
// 컨트롤러
@RateLimit(ruleSetId = "api-rules", throwOnReject = true)
@GetMapping("/api/data")
public Data getData() { ... }
```

```java
// Advice — 429와 503을 애플리케이션 자체 형식으로 렌더링
import org.fluxgate.spring.aop.RateLimitExceededException;
import org.fluxgate.spring.aop.RateLimitExceededExceptionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import java.util.Map;

@RestControllerAdvice
@Order(RateLimitExceededExceptionHandler.ORDER - 1) // before the starter's default advice
public class RateLimitExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(RateLimitExceptionHandler.class);

    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<Map<String, Object>> handleRateLimitExceeded(
            RateLimitExceededException e) {
        boolean unavailable = e.isServiceUnavailable();
        HttpStatus status =
            unavailable ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.TOO_MANY_REQUESTS;
        long retryAfterMillis = e.getRetryAfterMillis();
        // -1 when rate limiting is unavailable without a known wait: no Retry-After then
        long retryAfterSeconds = retryAfterMillis > 0 ? (retryAfterMillis + 999) / 1000 : -1;
        log.info("Rate limit response {}, retry after {}s", status.value(), retryAfterSeconds);

        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (retryAfterSeconds > 0) {
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
        }
        return response.body(
            Map.of(
                "error", unavailable ? "RATE_LIMITING_UNAVAILABLE" : "RATE_LIMITED",
                "message", unavailable ? "Rate limiting is unavailable" : "Rate limit exceeded",
                "retryAfterSeconds", retryAfterSeconds));
    }
}
```

서블릿 애플리케이션에서는 스타터가 자체 advice인 `RateLimitExceededExceptionHandler`로 이미 이 예외에
응답합니다. 순서는 `RateLimitExceededExceptionHandler.ORDER`(`Ordered.HIGHEST_PRECEDENCE + 1000`)여서
catch-all `@ExceptionHandler(Exception.class)`가 거부를 500으로 바꾸지 못합니다. 직접 만든 advice는
위 예처럼 이보다 먼저 오도록 순서를 지정해야 하며, 순서 없는 advice는 이 예외를 받지 못합니다.

`RateLimitExceededException`이 제공하는 정보:
- `isServiceUnavailable()` — Redis 장애 등으로 유량 제한을 할 수 없으면 `true`. 이때는 503으로 응답하세요
- `getRetryAfterMillis()` — 다음 요청이 성공할 때까지 기다려야 할 밀리초. 알 수 없으면 `-1`
- `getRateLimitResponse()` — `getLimit()`, `getRemainingTokens()`, `getResetTimeMillis()`를 포함한 전체 `RateLimitResponse`

---

## 웹 요청 밖에서 사용

`@RateLimit`이 서블릿 요청 밖에서 실행되는 메서드(`@Scheduled`, `@KafkaListener`, 일반 서비스
호출 등)에 붙어있으면 기록할 `HttpServletResponse`가 없습니다. 이 경우 `throwOnReject` 설정과
무관하게 Aspect가 항상 `RateLimitExceededException`을 던집니다.

웹 서버가 없는 애플리케이션에도 서블릿 클래스가 필요합니다. Aspect가 이 클래스를 사용하기 때문입니다.
없으면 `HttpServletRequest`에 대한 `NoClassDefFoundError`로 기동에 실패합니다.
`org.springframework:spring-web`과 `jakarta.servlet:jakarta.servlet-api`(Spring Boot 2.7에서는
`javax.servlet:javax.servlet-api`)를 의존성에 추가하고, Spring Boot 2.7과 3.5에서는
`spring.main.web-application-type=none`도 설정하세요. WebFlux 애플리케이션에는 서블릿 API만 추가하면 됩니다.

```java
@Service
public class DataProcessingService {

    // @Scheduled 작업에서 실행 — 항상 거부 시 예외 발생
    @RateLimit(ruleSetId = "batch-rules")
    public void processNextBatch() {
        // ...
    }
}
```

```java
@Component
public class BatchScheduler {

    private final DataProcessingService service;

    @Scheduled(fixedRate = 1000)
    public void run() {
        try {
            service.processNextBatch();
        } catch (RateLimitExceededException e) {
            log.warn("Batch rate-limited, retry after {}ms", e.getRetryAfterMillis());
        }
    }
}
```

---

## 필터 vs. Aspect

| 기준 | 필터 (`@EnableFluxgateFilter`) | Aspect (`@EnableFluxgateAspect` + `@RateLimit`) |
|------|-------------------------------|--------------------------------------------------|
| 활성화 방식 | URL 패턴에 매칭되는 모든 요청 | `@RateLimit`이 붙은 메서드만 |
| 세분성 | URL 패턴 | 개별 메서드 |
| Spring Security | `filter-order`에 따라 Security 전후 실행 | 모든 Spring 인터셉터 이후 실행 — principal 사용 가능 |
| 웹 요청 밖 | 해당 없음 | 지원 (`@Scheduled`, `@KafkaListener`, …), [서블릿 클래스](#웹-요청-밖에서-사용) 필요 |
| 엔드포인트당 복수 제한 | 요청당 룰셋 하나만 | 메서드마다 다른 `ruleSetId` 지정 가능 |
| 가중 permits | `fluxgate.ratelimit.cost-header`로 지원 | `permits` 속성으로 지원 |
| 예외 전파 | 429를 직접 기록 | `throwOnReject`로 커스텀 렌더링 가능 |
| 주요 사용 사례 | API Gateway 스타일 일괄 제한 | 세밀한 작업별 쿼터 |

두 모드 모두 동일한 `FluxgateRateLimitHandler`, Rate Limit 헤더, 응답 body 형식을 사용하므로
전환해도 클라이언트 측에서는 동작 차이가 없습니다.

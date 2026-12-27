# Request Context

모든 Rate Limit 결정은 `RequestContext`에서 시작합니다. 코어가 요청에 대해 보는 것은 이것뿐이므로,
여기에 무엇이 담기는지가 **어느 버킷이 소모될지**를 결정합니다.

[< 문서 색인으로](../../README.ko.md) | [English](../../en/customization/request-context.md)

---

## 담기는 내용

`org.fluxgate.core.context.RequestContext`는 불변이며 빌더로 만듭니다.

| 필드 | 서블릿 필터가 채우는 출처 | 사용처 |
|------|--------------------------|--------|
| `clientIp` | `remoteAddr`, 또는 전달 헤더를 신뢰할 때 그 값 | `PER_IP` 스코프 |
| `userId` | 인증된 principal. `identity.source`가 헤더를 켠 경우에만 `X-User-Id` 헤더 | `PER_USER` 스코프 |
| `apiKey` | `identity.source`가 헤더를 켠 경우에만 `X-API-Key` 헤더 | `PER_API_KEY` 스코프 |
| `endpoint` | 정규화된 요청 경로 | 규칙 매처, 메트릭 `endpoint` 태그, 로깅 |
| `alternativeEndpoints` | 특이하게 쓴 경로나 끝에 슬래시가 있는 경로를 달리 읽은 결과. 대부분의 요청에서는 비어 있습니다 (0.7.0부터) | 규칙 매처 |
| `method` | HTTP 메서드 | 규칙 매처, 메트릭 `method` 태그, 로깅 |
| `headers` | `collect-headers=true`일 때만, 허용 목록에 있는 요청 헤더 | 규칙 매처, 메트릭 레코더, 사용자 코드 |
| `attributes` | 아무것도 없음 — 사용자 영역입니다 | `CUSTOM` 스코프, 사용자 코드 |

`path` 필드와 `ruleSetId` 필드는 **없습니다**. 경로는 `endpoint`에 담기고, 룰셋 ID는
`FluxgateRateLimitHandler.tryConsume(context, ruleSetId)`의 별도 인자입니다.

## 필터가 만드는 방식

`org.fluxgate.spring.filter.RequestContextFactory`가 컨텍스트를 만들고, 필터와 `@RateLimit`
애스펙트가 이를 **공유**합니다. 그래서 두 모드에서 룰셋이 동일하게 동작합니다.

```
HTTP 요청
   │
   ├─ clientIp  ← ClientIpExtractor.extract(request, clientIpHeader, trust, trustedProxies)
   ├─ userId    ← principal 이름 (identity.source=PRINCIPAL, 기본값), opt-in 시 헤더
   ├─ apiKey    ← opt-in(HEADERS, PRINCIPAL_THEN_HEADERS) 시에만 request.getHeader("X-API-Key")
   ├─ endpoint  ← RequestPathResolver (정규화, 컨텍스트 경로 독립)
   ├─ alternativeEndpoints ← RequestPathResolver.resolveAll (Spring MVC가 읽는 경로)
   ├─ method    ← request.getMethod()
   ├─ headers   ← collect-headers=true일 때 허용 목록 헤더
   │
   └─ RequestContextCustomizer.customize(builder, request)   ← **마지막**에 실행. 모든 것을 덮어씁니다
          │
          └─ build()
```

커스터마이저가 마지막에 실행되는 것은 의도입니다. 커스터마이저가 설정한 값이 팩토리가 추출한 값을
이깁니다. `endpoint`를 바꿔도 `alternativeEndpoints`는 그대로 남으므로, 끝에 슬래시가 있는 경로에는 원래
경로의 규칙도 적용됩니다.

## `RequestContextCustomizer`

```java
package org.fluxgate.spring.filter;

@FunctionalInterface
public interface RequestContextCustomizer {
  RequestContext.Builder customize(RequestContext.Builder builder, HttpServletRequest request);
}
```

빈 하나만 등록하면 스타터가 자동으로 적용합니다. 이 예시의 `verifiedTenantId`는 먼저 실행되는
인증 필터가 인증된 사용자의 테넌트 소속을 검증한 뒤 설정하는 요청 속성입니다.

```java
@Bean
public RequestContextCustomizer requestContextCustomizer() {
    return (builder, request) -> {
        Object tenant = request.getAttribute("verifiedTenantId");
        if (tenant instanceof String && !((String) tenant).trim().isEmpty()) {
            builder.attribute("tenantId", (String) tenant);
        }
        return builder;
    };
}
```

### 가장 중요한 용도: 인증된 신원

기본값 `identity.source=PRINCIPAL`은 인증된 principal을 읽고 신원 헤더를 무시합니다.
`HEADERS`와 `PRINCIPAL_THEN_HEADERS`는 클라이언트가 제어할 수 있는 헤더를 명시적으로 켭니다.
신뢰할 수 있는 인증 엣지가 외부 값을 제거하고 검증한 신원을 공급할 때만 사용하세요. 커스터마이저는
마지막에 실행되어 이 보호를 덮어쓸 수 있으므로 인증된 신원을 원본 요청 헤더로 바꾸지 마세요.
Spring Security를 별도로 연동해야 하는 경우:

```java
@Bean
public RequestContextCustomizer authenticatedIdentityCustomizer() {
    return (builder, request) -> {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken)) {
            builder.userId(auth.getName());   // X-User-Id 헤더는 절대 쓰지 않습니다
            builder.apiKey(null);             // 클라이언트가 보낸 API 키는 버립니다
        }
        return builder;
    };
}
```

동작 조건 두 가지:

- FluxGate 필터가 Spring Security **이후**에 실행되어야 합니다. 그렇지 않으면 principal이 아직
  없습니다. 기본값 `fluxgate.ratelimit.filter-order=1`이 이미 이 조건을 만족합니다 — Spring
  Security 체인의 기본 순서는 `-100`입니다. 의도적으로 음수로 낮출 때만 깨집니다.
- 미인증 요청이 IP 버킷으로 폴백해 인증 티어의 쿼터를 물려받으면 안 된다면
  `fluxgate.ratelimit.missing-key-behavior=REJECT`와 함께 쓰세요.

### 신뢰된 클라이언트 IP

전달 헤더와 서비스에 직접 연결되는 프록시의 CIDR을 설정합니다. 팩토리는 연결한 프록시를 확인한 뒤
헤더를 받아들입니다. 커스터마이저에서 이 결과를 덮어쓰지 마세요. 아래 CIDR은 예시이므로 실제
Ingress 프록시 주소로 바꿔야 합니다.

```yaml
fluxgate:
  ratelimit:
    client-ip-header: CF-Connecting-IP
    trust-client-ip-header: true
    trusted-proxies:
      - 10.20.0.0/24
```

### `CUSTOM` 스코프용 복합 키

`CUSTOM` 규칙은 규칙의 `keyStrategyId`가 지정한 속성 **하나**를 읽습니다:

```java
@Bean
public RequestContextCustomizer compositeKeyCustomizer() {
    return (builder, request) -> {
        String userId = builder.build().getUserId();
        String clientIp = builder.build().getClientIp();

        // 각 구성 요소에 접두사를 붙여, 새니타이즈 후에도 모호해지지 않게 합니다.
        String composite = userId != null
            ? "ip:" + clientIp + ":user:" + userId
            : "ip:" + clientIp;

        builder.attribute("ipUser", composite);
        return builder;
    };
}
```

```java
RateLimitRule rule = RateLimitRule.builder("composite-rule")
    .scope(LimitScope.CUSTOM)
    .keyStrategyId("ipUser")
    .addBand(RateLimitBand.builder(Duration.ofMinutes(1), 10).build())
    .build();
```

멀티 테넌트 시스템에서는 `X-Tenant-Id`를 복사하기 전에 애플리케이션 경계에서 검증하고, 키에 테넌트와
주체를 모두 포함하세요(둘 다 콜론을 포함할 수 없으면 `tenantId + ":" + userId`). 그래야 한 테넌트가
다른 테넌트의 버킷을 소모하거나 초기화할 수 없습니다.

## 헤더 수집

`RequestContext.getHeaders()`는 옵트인하지 않으면 **비어 있습니다**:

```yaml
fluxgate:
  ratelimit:
    collect-headers: true
    header-allowlist:
      - X-Tenant-Id
      - X-Request-Id
```

매칭은 대소문자를 구분하지 않습니다. 다음 헤더는 허용 목록에 넣어도 **절대** 복사되지 않습니다:

`Authorization`, `Authentication`, `WWW-Authenticate`, `Proxy-Authenticate`, `Proxy-Authorization`, `Cookie`, `Set-Cookie`, `X-API-Key`, `X-Auth-Token`, `X-CSRF-Token`, `X-XSRF-Token`, `X-Amz-Security-Token`

`X-API-Key`는 신원 헤더를 명시적으로 켰을 때만 `RequestContext.getApiKey()`를 채웁니다.
헤더 맵에는 들어가지 않습니다. `fluxgate.ratelimit.identity.api-key-header`로 바꾼 헤더도 마찬가지입니다.
따라서 `header-present`나 `header-equals` 조건에 이런 헤더를 쓰는 규칙은 적용되지 않습니다.

기본값이 꺼짐인 이유는 컨텍스트가 메트릭 레코더로 넘어가 **영속화**될 수 있기 때문입니다 —
`MongoRateLimitMetricsRecorder`는 이를 MongoDB에 씁니다. 허용 목록에 넣는 헤더는 "저장하기로
선택한 데이터"로 취급하세요.

## HTTP 요청이 없는 호출

스케줄러나 메시지 리스너에서 호출된 `@RateLimit` 메서드에는 요청이 없습니다. 이때 애스펙트는
`RequestContextFactory.createForInvocation(endpoint, method)`로 최소 컨텍스트를 만들며,
`endpoint`(보통 `Type.method`)와 `method`(예: `INTERNAL`)만 설정됩니다.

신원 스코프는 해석할 값이 없으므로 `fluxgate.ratelimit.missing-key-behavior`가 결정합니다.
`FALLBACK_TO_IP`는 `ip:unknown` 키를 만들어 **모든 내부 호출이 하나의 버킷을 공유**하게 하고,
`REJECT`는 거부합니다. 내부 호출에는 보통 `GLOBAL` 규칙이 실제로 원하는 것입니다.

## 직접 만들기

테스트나 핸들러 직접 호출에서:

```java
RequestContext context = RequestContext.builder()
    .clientIp("10.0.0.1")
    .userId("user-123")
    .apiKey("key-abc")
    .endpoint("/api/orders")
    .method("POST")
    .attribute("tenantId", "acme")
    .build();
```

`fluxgate-testkit`이 이것을 인메모리 핸들러와 함께 묶어 제공합니다.
[fluxgate-testkit/README.md](../../../fluxgate-testkit/README.md)를 참고하세요.

---

## 관련 문서

- [Key Resolver](key-resolver.ko.md) - 컨텍스트가 버킷 키가 되는 과정
- [Filter Layer](../architecture/deep-dive/filter-layer.ko.md)
- [보안 정책](../../../SECURITY.md) - 신원 헤더 주의사항 전문
- [문서 색인](../../README.ko.md)

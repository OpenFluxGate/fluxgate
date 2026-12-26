# FluxGate Core 0.7.0

[English](release-0.7.0.md)

## 주요 변경

FluxGate 0.7.0은 Spring Boot 4 스타터를 추가하고, testkit을 처음으로 정식 게시하며, Spring Boot 2.7 스타터의 지원 종료를 예고합니다. 0.5.1의 수정이 모두 들어 있고, 0.7.0에만 있는 [보안 수정](#보안-수정)이 아홉 가지 더 있습니다. DNS 장애가 잠깐 있었을 때 재시작 전까지 Redis에 다시 연결하지 못하던 문제도 고쳤습니다. Envoy 인가 서비스와, `WebClient`처럼 Reactor Netty를 쓰는 애플리케이션에서 생길 수 있었습니다. 전체 변경은 [변경 기록](../CHANGELOG.md)에 있습니다.

**FluxGate와 Studio의 번호를 하나로 맞췄습니다.** 이 릴리스부터 FluxGate와 [FluxGate Studio](https://github.com/OpenFluxGate/fluxgate-studio)는 앞의 두 자리가 같습니다. FluxGate 0.7.x에는 Studio 0.7.x를 쓰면 됩니다. Studio가 0.6.0과 0.6.1을 이미 썼기 때문에 FluxGate 0.6.0은 없습니다.

## Maven 모듈

그룹은 `io.github.openfluxgate`, 버전은 모든 모듈이 `0.7.0`입니다. 스타터는 애플리케이션의 Spring Boot 버전에 맞는 것 하나만 넣습니다.

| 용도 | 아티팩트 | Java |
| --- | --- | --- |
| Spring Boot 4.0, 4.1, 4.2 (신규) | `fluxgate-spring-boot4-starter` | 17 이상 |
| Spring Boot 3.5 | `fluxgate-spring-boot3-starter` | 17 이상 |
| Spring Boot 2.7 (지원 종료 예정) | `fluxgate-spring-boot2-starter` | 11 이상 |
| 요청 제한 엔진 | `fluxgate-core` | 11 이상 |
| 규칙 저장소 | `fluxgate-mongo-adapter` | 11 이상 |
| 분산 카운터 | `fluxgate-redis-ratelimiter` | 11 이상 |
| 규칙 변경 알림 | `fluxgate-control-support` | 11 이상 (Spring 연동은 17 이상) |
| 애플리케이션 테스트 (신규) | `fluxgate-testkit` | 11 이상 |
| Envoy 인가 서비스 | `fluxgate-envoy-extauth` | 17 이상 |
| 부모 POM | `fluxgate` | |

```xml
<dependency>
    <groupId>io.github.openfluxgate</groupId>
    <artifactId>fluxgate-spring-boot4-starter</artifactId>
    <version>0.7.0</version>
</dependency>
```

## 올리는 방법

- **0.5.1에서 올릴 때:** 인스턴스를 차례로 재시작하면 됩니다. 애플리케이션에 넣은 FluxGate 모듈은 한 번에 모두 올리세요. 0.5.x와 0.7.0 모듈을 섞으면 애플리케이션이 시작하지 않거나 제한이 동작하지 않을 수 있습니다. 공개 API와 설정 속성, Redis와 MongoDB의 데이터가 그대로라서 두 버전을 함께 실행해도 됩니다. 올리기 전에 바로 아래 세 가지를 확인하세요.
- **직접 정한 API 키 헤더:** `fluxgate.ratelimit.identity.api-key-header`로 바꾼 헤더는 더 이상 요청 컨텍스트에 들어가지 않습니다. 이 헤더를 매처 조건에 쓰는 규칙은 적용되지 않아서 해당 요청이 이 제한 없이 통과하고, 직접 만든 `KeyResolver`나 메트릭 레코더도 이 헤더를 찾지 못합니다. [변경 기록](../CHANGELOG.md)의 Security 항목에 적힌 대로 그 규칙을 바꾸고, `KeyResolver`에서는 `context.getApiKey()`로 키를 읽으세요. 이 메서드는 `fluxgate.ratelimit.identity.source`가 `HEADERS`나 `PRINCIPAL_THEN_HEADERS`일 때만 키를 돌려줍니다. 기본값인 `PRINCIPAL`에서는 null이라서 여전히 키를 찾지 못합니다. 두 값은 요청 헤더를 신원으로 믿으므로, 바꾸기 전에 [쓸 수 있는 조건](ko/customization/request-context.ko.md#가장-중요한-용도-인증된-신원)을 확인하세요.
- **`/*`나 `/`로 끝나는 패턴**은 이제 끝에 슬래시가 붙은 경로에도 적용됩니다. `/files/*`가 `/files/`도 제한하고, 지금까지 아무 효과가 없던 `/files/` 같은 패턴도 동작합니다. 이런 패턴의 제한 값을 확인하세요.
- **Envoy 인가 서비스**는 route의 host에 포트가 있으면 시작하지 않습니다. 이런 host는 어떤 요청과도 맞지 않았습니다. 포트를 지우세요. `/api/my%20file`처럼 인코딩한 제외 패턴에는 이제 읽을 수 있는 형태인 `/api/my file`도 함께 적어야 합니다.
- **0.5.0에서 올릴 때:** 0.5.1에서 올릴 때와 같습니다. 그 전에 [변경 기록](../CHANGELOG.md)의 0.5.1 항목 맨 위에 있는 세 가지를 확인하세요.
- **0.3.x에서 올릴 때:** 0.5.0에서 Redis 키 형식이 바뀌었으므로 점검 시간을 잡으세요. [0.5.0 릴리스 노트](release-0.5.0.ko.md#03x에서-올릴-때)와 [마이그레이션 안내](ko/operations/migration-0.4.ko.md#업그레이드-체크리스트)의 체크리스트를 따르되, 버전은 0.5.0이 아니라 0.7.0으로 맞추세요. 규칙을 MongoDB에 둔 애플리케이션은 컬렉션에 새 고유 인덱스를 만들기 전에는 시작하지 않습니다. `X-User-Id`와 `X-API-Key` 헤더는 기본 설정에서 더 이상 신원으로 쓰이지 않아서, 사용자별·API 키별 제한이 IP별 제한이 됩니다. Redis가 멈춘 동안 제한 대상 요청은 통과하지 않고 503을 받습니다.
- **Spring Boot 4로 옮길 때:** `fluxgate-spring-boot3-starter`를 `fluxgate-spring-boot4-starter`로 바꿉니다. `@RateLimit`을 쓰면 `spring-boot-starter-aop`도 `spring-boot-starter-aspectj`로 바꾸세요. 애노테이션, 속성, 필터, aspect, 헬스, 메트릭의 이름은 같습니다. `fluxgate-redis-ratelimiter`와 `fluxgate-mongo-adapter`는 모든 스타터에서 선택 의존성이므로, 쓰는 모듈을 같은 0.7.0으로 직접 선언하세요. `mongodb-driver-sync`를 버전까지 지정해 선언했다면 지우세요. 옛 드라이버가 섞이면 Boot 4 애플리케이션이 시작하지 못합니다. 0.5.x의 Redis 모듈은 Boot 4.1과 4.2의 Redis 클라이언트에서 동작하지 않습니다. Spring은 Boot 4.0을 2026년 말까지만 관리하므로 새 애플리케이션은 4.1이나 4.2로 시작하세요. [안내](../fluxgate-spring-boot4-starter/README.ko.md)
- **Spring Boot 2.7에 머물 때:** 스타터는 위에 적은 것 말고는 전과 같이 동작하고, 시작할 때 경고를 한 번 남깁니다. 컴파일러는 `@RateLimit`, `@EnableFluxgateFilter`, `@EnableFluxgateAspect`를 제거 예정으로 알립니다. 경고를 오류로 처리하는 빌드는 여기서 멈춥니다. [일정과 옮기는 방법](../fluxgate-spring-boot2-starter/README.md#deprecated-in-070)

## 보안 수정

아홉 가지는 0.7.0에만 있습니다. 0.5.x에는 더 이상 수정을 내지 않습니다.

- 호출자가 요청 경로를 다르게 써서 제한을 피할 수 있었습니다. 컨텍스트 경로가 `/shop`인 Tomcat의 `/shop;x/api/login`이나, 경로 변수가 있는 컨트롤러의 `/api/../token`이 그 예입니다. 이제 FluxGate는 Spring MVC가 읽는 방식으로도 경로를 읽습니다. 0.5.0과 0.5.1은 여섯 가지 경우에 해당합니다. 각 경우와 올리기 전까지의 대책은 [변경 기록](../CHANGELOG.md)에 있습니다. 0.3.7 이하 버전은 언제나 해당합니다. 글자 하나를 퍼센트 인코딩하기만 해도 제한을 피할 수 있습니다.
- Envoy 인가 서비스가 클라이언트가 쓴 그대로의 경로를 route, 규칙과 비교했습니다. 경로를 정규화하지 않는 Envoy 뒤에서는 `/api/%6cogin`으로 `/api/login`의 제한을, 모든 Envoy 뒤에서는 `/api/items%3Abatch`로 `/api/items:batch`의 제한을 피할 수 있었습니다. 0.5.0과 0.5.1이 해당합니다.
- API 키가 평문으로 저장될 수 있었습니다. `fluxgate.ratelimit.identity.api-key-header`로 헤더 이름을 바꾸고, `collect-headers: true`로 켠 뒤, 그 헤더를 `header-allowlist`에 넣은 경우입니다.
- Redis 모듈이 `DEBUG` 로그에 버킷 키 전체를 남겨서 호출자의 API 키와 사용자 ID가 함께 남았습니다. 이전 버전이 모두 해당합니다.
- `allowed-keys`나 `denied-keys` 항목에 `+`, `/`, `=` 같은 문자가 있으면 기본 로그 레벨의 경고에 그 항목이 거의 그대로 나왔습니다. API 키를 적은 항목도 마찬가지입니다. 0.5.0과 0.5.1이 해당합니다.
- 로깅 MDC의 `referer`에 호출한 페이지의 주소가 그대로 들어가서, 그 안의 토큰이나 세션 ID가 로그에 남을 수 있었습니다. MDC를 출력하는 로그 형식을 쓰는 0.5.1 이하 버전이 해당합니다.
- Redis 비밀번호에 인코딩하지 않은 `/`, `?`, `#`가 있거나(Spring Boot 2.7에서는 `@`도) 주소에 호스트가 없으면 비밀번호의 일부가 로그에 남았습니다. 이런 주소는 원래도 동작하지 않았고, 이제 FluxGate가 거부합니다. 0.5.0과 0.5.1이 해당합니다. 0.3.7 이하 버전과 Redis 모듈 0.3.8은 시작할 때마다 비밀번호 전체를 로그에 남깁니다. 주소에 사용자 이름이 있고 Control Support를 쓰지 않을 때만 예외입니다. 이 버전에서 올린다면 옛 로그 파일을 지우고 비밀번호를 바꾸세요.
- MongoDB 비밀번호에 인코딩하지 않은 `/`가 있으면 시작 로그에 비밀번호가 보일 수 있었습니다. 이런 주소도 이제 FluxGate가 거부합니다. 0.5.0과 0.5.1이 해당합니다.
- Redis 모듈의 경고 하나에 Redis 비밀번호가 보일 수 있었습니다. 코드에서 `RedisMode.STANDALONE`을 고르고 URI를 두 개 이상 넘긴 애플리케이션만 해당합니다.

Envoy 인가 서비스에는 Boot 3 스타터와 Redis, MongoDB 모듈이 들어 있습니다. 그래서 Redis와 MongoDB 비밀번호에 관한 항목은 이 서비스에도 해당합니다.

직접 만든 `RequestContextCustomizer`도 확인하세요. 예전 안내에는 요청 헤더를 클라이언트 IP나 사용자 ID로 복사하는 예제가 있었는데, 그러면 호출자가 제한을 피할 수 있습니다. 경우별로 정리할 것은 [변경 기록](../CHANGELOG.md)의 Security 항목에 있습니다.

## 0.8.0에서 빠지는 것

0.8.0은 Boot 2 스타터를 제거하고 모든 모듈에 Java 17을 요구합니다. Java 11이나 Spring Boot 2.7을 쓰는 애플리케이션은 0.7.x에 머물면 됩니다. 0.7.0이 나온 뒤 최소 90일 동안 0.7.x에 FluxGate 자체 코드의 수정을 제공합니다. [Java 17 기준선](../GOVERNANCE.md#java-17-baseline-from-080)

## 내려받은 파일 확인

릴리스 워크플로는 정해진 릴리스 키로 서명한 태그에서만 게시하고, 빌드 출처 증명과 SBOM, 체크섬을 함께 붙입니다. 내려받은 JAR은 `gh attestation verify`로 확인할 수 있습니다. [확인 명령](../RELEASING.md#6-verify-the-github-release)

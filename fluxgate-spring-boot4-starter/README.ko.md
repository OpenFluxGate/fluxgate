# Spring Boot 4용 FluxGate 스타터

내장 Servlet 애플리케이션에서 `io.github.openfluxgate:fluxgate-spring-boot4-starter`를 사용합니다. 컴파일 기준은 Boot 4.0.10, Spring 7.0.11, Servlet 6.1, Java 17입니다. 독립 소비자 시험은 Boot 4.0.10·4.1.3·4.2.0과 JDK 17·21·25를 조합합니다. 배포 빌드는 JDK 21을 사용합니다. [English](README.md)

1. Core 소스에서 `./mvnw -pl fluxgate-spring-boot4-starter -am install -DskipTests`로 `0.6.0-SNAPSHOT`을 로컬에 설치합니다.
2. 소비자의 Boot 부모 또는 `spring-boot-dependencies` BOM을 선택합니다. 예를 들어 Boot 4.2.0 앱에는 Boot 4 스타터, `spring-boot-starter-webmvc`, 헬스·계측이 필요하면 `spring-boot-starter-actuator`를 선언합니다. Boot 3에서 옮길 때는 기존 스타터 좌표를 교체합니다. [Maven 예제](README.md)
3. 설정 클래스에 `@EnableFluxgateFilter(ruleSetId = "api", includePatterns = "/api/**")`를 선언합니다. `fluxgate.ratelimit.mode=IN_MEMORY`로 두고 같은 규칙 세트에 용량 1의 밴드를 구성하면 동일 버킷의 두 번째 요청은 429와 `Retry-After`를 반환합니다. [설정 예제](README.md)
4. 메서드 제한은 `spring-boot-starter-aspectj`, `@EnableFluxgateAspect`, `@RateLimit`를 사용합니다. Redis 공유 버킷과 Mongo 규칙 저장소는 같은 FluxGate 버전의 `fluxgate-redis-ratelimiter`, `fluxgate-mongo-adapter`를 앱의 일반 의존성으로 각각 추가하고 해당 백엔드를 켭니다.
5. `/actuator/health/fluxgate`에서 정상은 200, `DEGRADED`는 기본 503입니다. 앱의 `management.endpoint.health.status.http-mapping.degraded`가 우선합니다. Micrometer의 `fluxgate.requests` 카운터에서 `result=allowed`, `result=rejected` 증가를 확인할 수 있습니다.

부팅 시 자동 설정과 기존 공개 애너테이션을 그대로 사용합니다. 새 Redis 알림 수신기는 Jackson 3로 데이터를 읽으며, 기존 Control Support의 Jackson 2 발신기와 서명 키 및 메시지 형식을 공유합니다. Control Support의 선택 Spring 연동과 Envoy 서비스는 Boot 3 기준입니다. [전체 속성 참조](../fluxgate-spring-boot3-starter/README.md) · [실행 소비자](../.github/tests/starter-consumer/)

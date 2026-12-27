# Spring Boot 4용 FluxGate 스타터

내장 Servlet 애플리케이션에서 `io.github.openfluxgate:fluxgate-spring-boot4-starter`를 사용합니다. 스타터는 Spring Boot 4.0.10, Spring Framework 7.0.11, Servlet 6.1, Java 17로 컴파일합니다. 실제 애플리케이션 시험은 Boot 4.0.10, 4.1.3, 4.2.0과 JDK 17, 21, 25를 조합합니다. 배포 빌드는 JDK 21을 사용합니다. [English](README.md)

애플리케이션의 Boot 부모 POM이나 `spring-boot-dependencies` BOM(예: `org.springframework.boot:spring-boot-dependencies:4.2.0`)을 사용합니다. 먼저 이 저장소에서 `./mvnw -pl fluxgate-spring-boot4-starter -am install -DskipTests`로 개발 버전을 로컬에 설치합니다. 그다음 애플리케이션에 다음 의존성을 추가합니다.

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

설정 클래스에 `@EnableFluxgateFilter(ruleSetId = "api", includePatterns = "/api/**")`를 붙이고, 1분에 요청 하나만 허용하는 규칙을 다음과 같이 설정합니다. 같은 버킷의 첫 요청은 성공하고, 두 번째 요청은 429와 `Retry-After`를 받습니다.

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

| 기능 | 애플리케이션 의존성 또는 설정 |
|---|---|
| 인메모리 제한 | 스타터와 규칙 세트만 있으면 됩니다. JVM마다 버킷을 따로 가집니다. |
| 서블릿 필터 | `spring-boot-starter-webmvc`와 `@EnableFluxgateFilter` |
| 메서드 제한 | `spring-boot-starter-aspectj`, `@EnableFluxgateAspect`, `@RateLimit`. Spring MVC가 제한 예외를 429나 503으로 바꿉니다. |
| 헬스와 메트릭 | `spring-boot-starter-actuator`. FluxGate 헬스 구성 요소의 `DEGRADED`는 기본적으로 HTTP 503입니다. 애플리케이션이 지정한 `management.endpoint.health.status.http-mapping.degraded`가 우선합니다. `/actuator/health/fluxgate`는 `management.endpoint.health.show-components`를 `always`로 두기 전에는 404를 응답합니다. `fluxgate.requests` 카운터에는 `result=allowed` 또는 `rejected`가 붙습니다. |
| Redis 공유 버킷 | 같은 FluxGate 버전의 `io.github.openfluxgate:fluxgate-redis-ratelimiter`를 애플리케이션 의존성으로 추가합니다. `fluxgate.redis.enabled=true`, `fluxgate.redis.uri`, `fluxgate.ratelimit.mode=REDIS`를 설정합니다. Boot 4.1과 4.2는 Lettuce 7을 쓰며, Redis 모듈은 0.7.0부터 이를 지원합니다. |
| MongoDB 규칙 저장소 | 같은 버전의 `io.github.openfluxgate:fluxgate-mongo-adapter`를 애플리케이션 의존성으로 추가하고 `fluxgate.mongo` 아래의 `enabled=true`, `uri`, `database`를 설정합니다. |
| 서명된 규칙 변경 알림 | Boot 4의 Redis Pub/Sub 수신기는 Jackson 3를 사용합니다. 기존 Control Support 발신기는 Jackson 2 메시지, 채널, 서명 키를 그대로 쓰면 됩니다. |

Redis와 MongoDB 모듈을 POM에서 `<optional>`로 선언하지 마세요. Boot 4의 Maven 플러그인은 실행 JAR에서 optional 의존성을 뺍니다.

Boot 3에서 옮길 때는 스타터 좌표를 바꿉니다. `@RateLimit`을 쓰면 `spring-boot-starter-aop`도 Boot 4의 새 이름인 `spring-boot-starter-aspectj`로 바꾸세요. `mongodb-driver-sync`를 버전까지 지정해 선언했다면 지우세요. 옛 드라이버가 섞이면 Boot 4 애플리케이션이 시작하지 못합니다. 공개 애노테이션(`org.fluxgate.spring.annotation`)은 모든 스타터에서 같습니다. 라이브러리 버전은 애플리케이션이 고른 Boot BOM이 정하게 두세요. Control Support의 선택 기능인 Spring 연동과 별도 Envoy 서비스는 계속 Boot 3 기준입니다.

[필터, 애스펙트, 전체 속성 참조](../fluxgate-spring-boot3-starter/README.md) · [시험용 애플리케이션](../.github/tests/starter-consumer/) · [Spring Boot 4 마이그레이션 가이드](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide) · [Boot 4.0.10 BOM](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.0.10/spring-boot-dependencies-4.0.10.pom)

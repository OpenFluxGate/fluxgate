# FluxGate 문서

FluxGate 문서에 오신 것을 환영합니다.

[English](README.md) | 한국어

---

## 문서 구조

### 아키텍처

- [아키텍처 개요](ko/architecture/README.ko.md) - 시스템 아키텍처, 다이어그램, 핵심 개념
- [기초 지식](ko/architecture/base-knowledge.ko.md) - Rate Limiting 기본 개념
- **Deep Dive (소스코드 분석)**
  - [전체 Deep Dive](ARCHITECTURE_DEEP_DIVE.ko.md) - Filter → Handler → Engine → RateLimiter → Storage → Reload 한 문서
  - [Filter Layer](ko/architecture/deep-dive/filter-layer.ko.md) - 요청 가로채기, RequestContext
  - [Handler Layer](ko/architecture/deep-dive/handler-layer.ko.md) - Rate Limiting 조율
  - [Engine Layer](ko/architecture/deep-dive/engine-layer.ko.md) - 룰셋 해석, 캐싱
  - [RateLimiter Layer](ko/architecture/deep-dive/ratelimiter-layer.ko.md) - 토큰 버킷 실행
  - [Redis RateLimiter](ko/architecture/deep-dive/redis-ratelimiter.ko.md) - Lua 계약, 키 포맷
  - [Storage Layer](ko/architecture/deep-dive/storage-layer.ko.md) - Redis, MongoDB
  - [Hot Reload](ko/architecture/deep-dive/hot-reload.ko.md) - 핫 리로드 메커니즘
- [알고리즘 분석](ko/architecture/algorithm-analysis.ko.md) - 토큰 버킷 복잡도와 Lua 최적화

### 가이드

- [**Envoy Gateway 연동과 로컬 테스트**](ko/guides/envoy-local-testing.ko.md) - 기존 환경 연결, 200·403·429 확인, 실제 서비스 Pod 연결, 최초 설치와 문제 해결
- [**YAML 룰 세트 가이드**](ko/guides/yaml-rule-sets.ko.md) - `fluxgate.ratelimit.rule-sets`: 매처, 알고리즘, 달력 쿼터, 접근 제어, 기동 시 검증
- [**@RateLimit 애노테이션 가이드**](ko/guides/annotation.ko.md) - `@EnableFluxgateAspect`, 모든 애노테이션 속성, 예외 처리, 웹 요청 밖에서 사용하는 법, Filter vs. Aspect 결정 테이블

### 커스터마이징

- [Request Context](ko/customization/request-context.ko.md) - 요청 컨텍스트 커스터마이징, 인증된 principal로 신원 설정
- [Key Resolver](ko/customization/key-resolver.ko.md) - Rate Limit 키 커스터마이징과 새니타이즈

### 운영

- [0.4 마이그레이션](ko/operations/migration-0.4.ko.md) - 0.3.x에서 올라올 때의 영향과 체크리스트

---

## 빠른 링크

- [메인 README](../README.ko.md) - 시작 가이드
- [0.7.0 릴리스 노트](release-0.7.0.ko.md) - Maven 모듈, 올리는 방법, 함께 쓰는 Studio 버전
- [CHANGELOG](../CHANGELOG.md) - 변경 내역과 Breaking 목록
- [보안 정책](../SECURITY.md) - 신고 절차, 보안 기본값, 테넌트 격리
- [기여 가이드](../CONTRIBUTING.ko.md)
- [샘플 애플리케이션](../fluxgate-samples/README.md) - 예제 구현
- [GitHub 저장소](https://github.com/OpenFluxGate/fluxgate)

---

## 모듈 문서

| 모듈 | 설명 | README |
|------|------|--------|
| `fluxgate-core` | 핵심 Rate Limiting 엔진, SPI, 인메모리 Limiter | [README](../fluxgate-core/README.md) |
| `fluxgate-redis-ratelimiter` | Redis 토큰 버킷 저장소, Lua 계약, 키 포맷 | [README](../fluxgate-redis-ratelimiter/README.md) |
| `fluxgate-mongo-adapter` | MongoDB 규칙 관리 | [README](../fluxgate-mongo-adapter/README.md) |
| `fluxgate-spring-boot4-starter` | Spring Boot 4.x 자동 구성 | [README](../fluxgate-spring-boot4-starter/README.ko.md) |
| `fluxgate-spring-boot3-starter` | Spring Boot 3.x 자동 구성, 전체 프로퍼티 레퍼런스 | [README](../fluxgate-spring-boot3-starter/README.md) |
| `fluxgate-spring-boot2-starter` | Spring Boot 2.7.x 자동 구성 (javax.servlet), 0.7.0에서 deprecated | [README](../fluxgate-spring-boot2-starter/README.md) |
| `fluxgate-control-support` | `@NotifyRuleChange`와 Redis 규칙 변경 통지기 | [메인 README](../README.ko.md#컨트롤-플레인-fluxgate-control-support) |
| `fluxgate-testkit` | 인메모리 핸들러, 규칙 빌더, JUnit 5 확장, 헤더 어서션, 장애 주입 | [README](../fluxgate-testkit/README.md) |

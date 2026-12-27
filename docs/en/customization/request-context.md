# Request Context

Every rate limit decision starts from a `RequestContext`. It is the only thing the core sees of your
request, so what it contains decides which bucket gets spent.

[< Back to Documentation Index](../../README.md) | [한국어](../../ko/customization/request-context.ko.md)

---

## What it holds

`org.fluxgate.core.context.RequestContext` is immutable and built through a builder.

| Field | Populated by the servlet filter from | Used by |
|-------|--------------------------------------|---------|
| `clientIp` | `remoteAddr`, or the forwarding header when it is trusted | `PER_IP` scope |
| `userId` | the authenticated principal; the `X-User-Id` header only when `identity.source` opts into headers | `PER_USER` scope |
| `apiKey` | the `X-API-Key` header only when `identity.source` opts into headers | `PER_API_KEY` scope |
| `endpoint` | the normalized request path | rule matchers, metrics `endpoint` tag, logging |
| `alternativeEndpoints` | the other ways to read an unusual path or one with a slash at the end, empty for most requests (since 0.7.0) | rule matchers |
| `method` | the HTTP method | rule matchers, metrics `method` tag, logging |
| `headers` | allow-listed request headers, only when `collect-headers=true` | rule matchers, metrics recorders, your own code |
| `attributes` | nothing — this is yours | `CUSTOM` scope, your own code |

There is no `path` field and no `ruleSetId` field. The path lives in `endpoint`, and the rule set id
is a separate argument to `FluxgateRateLimitHandler.tryConsume(context, ruleSetId)`.

## How the filter builds it

`org.fluxgate.spring.filter.RequestContextFactory` builds the context, and the filter and the
`@RateLimit` aspect share it — so a rule set behaves identically in both modes.

```
HTTP request
   │
   ├─ clientIp  ← ClientIpExtractor.extract(request, clientIpHeader, trust, trustedProxies)
   ├─ userId    ← principal name (identity.source=PRINCIPAL, the default), or the header on opt-in
   ├─ apiKey    ← request.getHeader("X-API-Key") only on opt-in (HEADERS, PRINCIPAL_THEN_HEADERS)
   ├─ endpoint  ← RequestPathResolver (normalized, context-path independent)
   ├─ alternativeEndpoints ← RequestPathResolver.resolveAll (as Spring MVC reads the path)
   ├─ method    ← request.getMethod()
   ├─ headers   ← allow-listed headers, if collect-headers=true
   │
   └─ RequestContextCustomizer.customize(builder, request)   ← runs LAST, wins over everything
          │
          └─ build()
```

The customizer runs last on purpose: whatever it sets overrides what the factory extracted. A new
`endpoint` does not remove the `alternativeEndpoints`, so for a path with a slash at the end the rules
for the original path still apply.

## `RequestContextCustomizer`

```java
package org.fluxgate.spring.filter;

@FunctionalInterface
public interface RequestContextCustomizer {
  RequestContext.Builder customize(RequestContext.Builder builder, HttpServletRequest request);
}
```

Register one bean; the starter picks it up automatically. Here an earlier authentication filter
sets `verifiedTenantId` only after validating the authenticated user's tenant membership.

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

### The most important use: authenticated identity

The default `identity.source=PRINCIPAL` reads the authenticated principal and ignores identity
headers. `HEADERS` and `PRINCIPAL_THEN_HEADERS` explicitly opt into client-controlled headers;
use them only behind an authenticating edge that removes untrusted values and supplies verified
identities. A customizer runs last and can undo these protections, so never replace an authenticated
identity with a raw request header. For a custom Spring Security integration:

```java
@Bean
public RequestContextCustomizer authenticatedIdentityCustomizer() {
    return (builder, request) -> {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken)) {
            builder.userId(auth.getName());   // never the X-User-Id header
            builder.apiKey(null);             // drop any client supplied API key
        }
        return builder;
    };
}
```

Two conditions for this to work:

- The FluxGate filter must run **after** Spring Security, otherwise there is no principal yet. The
  default `fluxgate.ratelimit.filter-order=1` already satisfies this — Spring Security's chain
  defaults to order `-100`. Only a deliberately negative value breaks it.
- Combine it with `fluxgate.ratelimit.missing-key-behavior=REJECT` if an unauthenticated request
  must not fall back to the IP bucket and inherit the authenticated tier's quota.

### Trusted client IP

Configure a forwarding header and the CIDRs of the proxies that actually connect to the service.
The factory verifies the peer before accepting the header. Do not overwrite its result in a customizer.
The CIDRs below are examples; replace them with your actual ingress proxy addresses.

```yaml
fluxgate:
  ratelimit:
    client-ip-header: CF-Connecting-IP
    trust-client-ip-header: true
    trusted-proxies:
      - 10.20.0.0/24
```

### Composite keys for `CUSTOM` scope

A `CUSTOM` rule reads one attribute, named by the rule's `keyStrategyId`:

```java
@Bean
public RequestContextCustomizer compositeKeyCustomizer() {
    return (builder, request) -> {
        String userId = builder.build().getUserId();
        String clientIp = builder.build().getClientIp();

        // Prefix each component so the parts stay unambiguous after sanitisation.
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

For a multi-tenant system, validate `X-Tenant-Id` at your application boundary before copying it,
and include both tenant and subject in the key (`tenantId + ":" + userId` when neither can contain a
colon), so one tenant cannot spend or reset another tenant's bucket.

## Header collection

`RequestContext.getHeaders()` is **empty** unless you opt in:

```yaml
fluxgate:
  ratelimit:
    collect-headers: true
    header-allowlist:
      - X-Tenant-Id
      - X-Request-Id
```

Matching is case-insensitive. These headers are **never** copied, whatever the allow list says:

`Authorization`, `Authentication`, `WWW-Authenticate`, `Proxy-Authenticate`, `Proxy-Authorization`, `Cookie`, `Set-Cookie`, `X-API-Key`, `X-Auth-Token`, `X-CSRF-Token`, `X-XSRF-Token`, `X-Amz-Security-Token`

`X-API-Key` populates `RequestContext.getApiKey()` only when identity headers are explicitly enabled;
it never enters the header map. The same holds for the header that
`fluxgate.ratelimit.identity.api-key-header` names instead. A rule whose `header-present` or
`header-equals` condition names such a header therefore never applies.

Collection is off by default because the context is handed to metrics recorders that may **persist**
it — `MongoRateLimitMetricsRecorder` writes it to MongoDB. Treat anything you allow-list as data you
are choosing to store.

## Invocations without an HTTP request

A `@RateLimit` method called from a scheduled task or a message listener has no request. The aspect
then builds a minimal context through `RequestContextFactory.createForInvocation(endpoint, method)`,
which sets only `endpoint` (typically `Type.method`) and `method` (such as `INTERNAL`).

Identity scopes have nothing to resolve there, so `fluxgate.ratelimit.missing-key-behavior` decides
what happens: `FALLBACK_TO_IP` produces the key `ip:unknown` — one shared bucket for every such
invocation — and `REJECT` rejects. For internal invocations, a `GLOBAL` rule is usually what you
actually want.

## Building one by hand

In a test or when calling a handler directly:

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

`fluxgate-testkit` packages this together with an in-memory handler — see
[fluxgate-testkit/README.md](../../../fluxgate-testkit/README.md).

---

## Related

- [Key Resolver](key-resolver.md) - how a context becomes a bucket key
- [Filter Layer](../architecture/filter-layer.md)
- [Security Policy](../../../SECURITY.md) - the identity-header caveat in full
- [Documentation Index](../../README.md)

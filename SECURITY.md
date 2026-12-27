# Security Policy

> **0.5.x** includes starters for Boot 2 and Boot 3. See the [release readiness checks](docs/release-0.5.0-readiness.md) and the [Spring dependency notice for applications](docs/release-0.5.0-readiness.md#spring-dependency-notice). The next release, 0.7.0, adds a Boot 4 starter and deprecates the Boot 2 starter ([roadmap](ROADMAP.md)).


## Supported Versions

Security fixes are applied to the latest released FluxGate line. Projects should upgrade to the newest published version before reporting an issue against an older release.

| Version | Supported | Spring Boot starters |
|---|---|---|
| 0.7.x | Yes, once published | Boot 2.7 (deprecated), Boot 3.5 and Boot 4.0 to 4.2 |
| 0.5.x | Until 0.7.0 is published | Boot 2.7 and Boot 3.5 |
| Older than 0.5.0 | No | |

Upstream Spring maintenance differs by starter. Spring still maintains Boot 4 as open source;
Boot 2.7 and 3.5 receive no further public Spring fixes. See the
[support matrix](GOVERNANCE.md#supported-spring-boot-and-java-matrix).

Boot 2.7.18, Boot 3.5.16 and the Spring libraries they manage have open critical advisories
without a public fix (checked in December 2026). Look whether your application uses one of these
features:

- `EndpointRequest` or `PathRequest` in security rules: [GHSA-qrf8-rpgm-gx6r](https://github.com/advisories/GHSA-qrf8-rpgm-gx6r)
- Server-Sent Events from functional endpoints: [GHSA-cqhh-73qg-8434](https://github.com/advisories/GHSA-cqhh-73qg-8434)
- Server-Sent Events with rendered view fragments, Boot 3.5 only: [GHSA-j9f9-w8pj-32f8](https://github.com/advisories/GHSA-j9f9-w8pj-32f8)
- `XsltView`: [GHSA-pc63-qcmh-9cmg](https://github.com/advisories/GHSA-pc63-qcmh-9cmg)
- HTTP Invoker, Boot 2.7 only: [GHSA-4wrc-f8pq-fpqp](https://github.com/advisories/GHSA-4wrc-f8pq-fpqp)
- Response headers of Spring Security in a servlet application, Boot 2.7 only: [GHSA-mf92-479x-3373](https://github.com/advisories/GHSA-mf92-479x-3373)
- Header conditions of WebFlux functional endpoints: [GHSA-9qf2-26p9-2q2q](https://github.com/advisories/GHSA-9qf2-26p9-2q2q)

FluxGate uses none of them, and neither does the Envoy service, which bundles Boot 3.5.16. Scanners
report most of them all the same, because the older starters, Control Support and the Envoy service
depend on Spring. Boot 4.0.10, 4.1.3 and later contain the fixes.

The Boot 2 starter is deprecated in 0.7.0 and removed in 0.8.0. Fixes for FluxGate's own code in
it continue on 0.7.x for at least 90 days after the 0.7.0 release, even if 0.8.0 ships earlier.
From 0.8.0 every FluxGate module requires Java 17.
[Boot 2 deprecation](fluxgate-spring-boot2-starter/README.md#deprecated-in-070)

<a id="050-source-preparation"></a>

### Support scope of 0.5.x

0.5.x is a published release line, not an LTS support commitment: no LTS maintenance period, backport scope
or end-of-life date has been committed ([end-of-life policy](GOVERNANCE.md#end-of-life)). See the
[compatibility matrix](GOVERNANCE.md#supported-spring-boot-and-java-matrix).
Java 11-compatible transport dependencies receive public security patches. Upstream security
support for the Spring versions depends on their respective support lines. The
[Spring dependency notice](docs/release-0.5.0-readiness.md#spring-dependency-notice)
lists the advisories, the scope of the CI exceptions, and how to check an application's
resolved Spring versions.

Modern server and sample logging uses [Logback 1.6.5](https://logback.qos.ch/news.html),
including the MDC discriminator security fix. The Java 11 / Boot 2 sample retains SLF4J 1.7
and Logback 1.2.13 for compatibility; that logging line is end of life. Its resolved graph
also includes legacy Spring Data and SnakeYAML advisories. It is a compatibility example,
not a security-supported deployment template. Audits include samples as well as SDK/server
modules; findings in those legacy graphs are not hidden by a clean SDK scan.

The maintained server baseline and legacy compatibility scope must be settled before any FluxGate
line is published as LTS. Application dependency and configuration checks remain necessary. The OSS build
uses publicly available Spring dependencies.

## Reporting a Vulnerability

Do not open a public GitHub issue for a suspected vulnerability. Report it privately through GitHub's private vulnerability reporting for this repository ("Security" tab → "Report a vulnerability"), or contact the maintainers using the security contact listed in the repository profile.

Include:

- Affected FluxGate version and modules.
- Reproduction steps or a minimal proof of concept.
- Expected impact, such as bypass, denial of service, data exposure, or privilege escalation.
- Deployment assumptions, especially proxy, Redis, MongoDB, and Spring Boot versions.

What to expect:

- **Acknowledgement** within 5 business days, with an initial severity assessment.
- **Triage and a fix plan** within 15 business days for anything rated High or Critical.
- **Disclosure** coordinated with you: a fix ships first, then a GitHub Security Advisory naming the affected versions, and a `### Security` entry in [CHANGELOG.md](CHANGELOG.md). We credit reporters who want to be credited.
- Findings that turn out to be deployment misconfiguration rather than a library defect are answered with documentation, not an advisory. We will say so explicitly rather than closing silently.

Please give us a chance to ship a fix before publishing. There is no bug bounty.

## Secure Defaults

Spring Boot auto-configuration ships hardened defaults, so a version upgrade alone adopts the safe behaviour:

| Property | Default | Why |
|----------|---------|-----|
| `fluxgate.ratelimit.failure-behavior` | `DENY` | A limiter failure (Redis down, script error) answers HTTP 503 instead of letting the request through unlimited |
| `fluxgate.ratelimit.missing-rule-behavior` | `DENY` | A request whose rule set cannot be found is rejected rather than unlimited |
| `fluxgate.ratelimit.missing-key-behavior` | `FALLBACK_TO_IP` | A missing identity limits by IP. Set `REJECT` when an anonymous caller must not inherit the authenticated tier's quota |
| `fluxgate.ratelimit.trust-client-ip-header` | `false` | Forwarded client IP headers are ignored, so a client cannot choose its own rate limit bucket |
| `fluxgate.ratelimit.trusted-proxies` | `[]` (empty) | Nothing is trusted to set a forwarding header until you say so |
| `fluxgate.ratelimit.collect-headers` | `false` | Request headers are not copied into `RequestContext`, which metrics recorders may persist |
| `fluxgate.ratelimit.header-allowlist` | `[]` (empty) | Even with collection enabled, only explicitly listed headers are copied |
| `fluxgate.ratelimit.log-query-string` | `false` | Query strings routinely carry tokens, so they stay out of the logging MDC. The `Referer` header is cut at the first `?`, `#` or `;`, because a fragment can hold a token too, and the path a `;jsessionid` |
| `fluxgate.redis.fail-fast` | `false` | Redis being down does not fail startup; the limiter degrades and reconnects, and `failure-behavior` decides what requests get |

Applications that intentionally need fail-open behavior can opt in with `ALLOW`. A better option for most deployments is `fluxgate.ratelimit.fallback.mode=IN_MEMORY`, which keeps limits in force per instance during a Redis outage instead of choosing between "allow everything" and "reject everything".

### Trusted proxies

`trust-client-ip-header=true` on its own is not enough. Configure the proxies that are allowed to set the header:

```yaml
fluxgate:
  ratelimit:
    trust-client-ip-header: true
    client-ip-header: X-Forwarded-For
    trusted-proxies:
      - 10.0.0.0/8          # internal load balancers
      - 2001:db8::/32       # IPv6 is supported
```

With a list configured, FluxGate walks the `X-Forwarded-For` value from the right, skipping trusted hops, and takes the first candidate that is not a trusted proxy. When the remote address is **not** in the list the header is ignored entirely and the remote address is used, because the header is then either forged or the deployment is misconfigured. Every candidate must parse as an IPv4 or IPv6 literal of at most 45 characters, otherwise the walk ends and the remote address is used. Hostnames are never resolved, so a header value cannot trigger a DNS lookup.

With an **empty** list and trust enabled, the **right-most** hop is used, or the remote address when that hop is not an IP address. The immediate proxy appended it, so it is harder to forge than the left-most client-supplied value. Nothing can be verified end-to-end, however, so configure `trusted-proxies` for any multi-hop deployment. One WARN is logged at startup. **`trust-client-ip-header=true` with an empty `trusted-proxies` should be treated as an unfinished configuration, not a supported one.**

Your proxy must also strip incoming client-supplied forwarding headers. FluxGate cannot tell a header your load balancer appended from one the client sent.

### Identity headers are client input

`PER_USER` reads `RequestContext.userId` and `PER_API_KEY` reads `RequestContext.apiKey`. Since 0.4 the servlet filter ignores the identity headers unless you ask for them. It takes the user id from the authenticated principal and sets no API key:

```yaml
fluxgate:
  ratelimit:
    identity:
      source: PRINCIPAL          # the default; also HEADERS | PRINCIPAL_THEN_HEADERS
```

This holds with or without Spring Security, and the effective value is logged once at startup. A request without a principal follows `missing-key-behavior`.

`HEADERS` reads both values **from request headers** (`user-id-header` and `api-key-header`, by default `X-User-Id` and `X-API-Key`). `PRINCIPAL_THEN_HEADERS` does so too, except that an authenticated principal wins over the user id header. A client then chooses which bucket it spends: sending a different `X-User-Id` per request bypasses a per-user limit, and sending someone else's identifier exhausts their quota. Use these sources only for a gateway behind an authenticating edge that sets or strips those headers. Startup logs a WARN naming them.

To decide in code, register a `RequestContextCustomizer`. It runs last and overrides whatever the filter extracted:

```java
@Bean
public RequestContextCustomizer authenticatedIdentityCustomizer() {
  return (builder, request) -> {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
      builder.userId(auth.getName());          // never the X-User-Id header
      builder.apiKey(null);                    // drop any client supplied API key
    }
    return builder;
  };
}
```

Two further points:

- **The default `fluxgate.ratelimit.filter-order=1` already runs after Spring Security** (whose chain defaults to `-100`), so you do not need to configure anything. Only a deliberately negative value breaks this — see [Filter order trade-off](#filter-order-trade-off).
- Combine it with `fluxgate.ratelimit.missing-key-behavior=REJECT` if an unauthenticated request must not fall back to the IP-based bucket and inherit the authenticated tier's quota.

### Filter order trade-off

There are two defensible places to put the filter, and the choice is a real trade-off rather than a best practice:

| `filter-order` | Runs | What works | What you give up |
|----------------|------|-----------|------------------|
| `1` (default) | After Spring Security (`-100`) | `PER_USER` from the authenticated principal (`identity.source=PRINCIPAL`); `CUSTOM` and `PER_API_KEY` from what a `RequestContextCustomizer` sets | Authentication runs before the limit, so a flood still pays for JWT validation or a session lookup |
| `< -100` | Before Spring Security | `PER_IP` only, as a cheap pre-auth shield that sheds load before any crypto | No principal exists yet, so a principal-based customizer and `identity.source=PRINCIPAL` silently resolve nothing — every identity scope degrades per `missing-key-behavior` |

Registering **two** filters is often the right answer: a pre-auth `PER_IP` filter with a generous limit, and a post-auth filter with the real per-user quotas. Give them different `include-patterns` and rule set ids.

`X-API-Key` and the header named by `identity.api-key-header` are never copied into `RequestContext.getHeaders()`, even when header collection is enabled and the header is allow-listed. When `identity.source` reads headers, the value still fills `RequestContext.getApiKey()`. `Session-Id` is likewise no longer collected — it used to be copied unconditionally.

### Key sanitisation

Resolved key values are namespaced and normalised before they become part of a bucket key:

- Each value carries a scope prefix: `ip:`, `user:`, `key:`, `custom:`, or the constant `global`. A `userId` that happens to look like `10.0.0.5` can no longer share a bucket with a real client IP.
- The value after the prefix is encoded **injectively**, so a value cannot inject **storage metacharacters** or break out of the cluster hash tag (`{` and `}` cannot escape the `{...}` tag, and `*`, `?`, `[` cannot smuggle a glob into a `SCAN` pattern), and two identities can never share a bucket because sanitising made them look alike:
  - a value of at most 256 characters from `[A-Za-z0-9._:@-]` that does not start with `h:` is kept unchanged, so with `PER_API_KEY` the API key itself is part of the Redis key and anyone who can read Redis can read it. To avoid that, let a `RequestContextCustomizer` replace the key with a hash of it;
  - any other value of at most 237 characters becomes `h:` + the value with every disallowed character replaced by `_` + `:` + the first 16 hex digits (a 64-bit truncated digest) of its SHA-256, so `a+1` becomes `h:a_1:<16 hex>` and no longer collides with `a_1`;
  - a longer value becomes `h:<64 hex>`, the full SHA-256, which bounds key length and Redis memory per caller.
- The scope prefix stays outside the encoding: `user:h:a_1:<16 hex>`, `user:h:<64 hex>`. The 256-character limit applies to the value; the prefix comes on top.
- Sanitising is **not idempotent** (no injective encoding can be): a value starting with `h:` is encoded again, so sanitise a raw value exactly once. `LimitScopeKeyResolver` sanitises the value and builds the key with `RateLimitKey.ofSanitized`; a custom `KeyResolver` should use `RateLimitKey.of(prefix, rawValue)` for the same shape, while `RateLimitKey.of(full)` sanitises the whole string, prefix included. Either way a custom resolver cannot bypass sanitisation.
- `allowed-keys` / `denied-keys` entries are normalised the same way; an entry already in encoded form (`user:h:...`, copied from a Redis key) is kept as is. Only the built-in prefixes (`ip:`, `user:`, `key:`, `custom:`) are recognised, so an entry with a custom prefix (`tenant:`) whose value gets rewritten must be written in encoded form (`tenant:h:a_1:<16 hex>`).
- `:` is deliberately **allowed**, because a composite `CUSTOM` key uses it as a separator (`ip:10.0.0.1:user:u-1`). In a **rule id** or **rule set id** it is escaped, so two ids can never share a bucket.
- Log messages mask key values: a line shows at most the first four characters plus `***`. Before 0.7.0 the Redis module logged whole bucket keys at `DEBUG`, and the `WARN` about an `allowed-keys` or `denied-keys` entry that gets rewritten showed nearly all of it.
- The logging MDC is different. The filter puts `userId` and `clientIp` there in clear text and only `apiKey` masked, so a log format that prints the MDC, such as the JSON one in the README, stores both with every line of a request. Leave them out of the format when your logs must not hold personal data.

When you build a composite `CUSTOM` key yourself, prefix each component (`"ip:" + ip + ":user:" + userId`) so the components stay unambiguous after sanitisation.

## Redis and Tenant Isolation

Redis bucket keys use the `fluxgate:bucket:{<ruleSetId>:<ruleId>:<keyValue>}:<bandKeyLabel>` layout. The `{...}` hash tag pins all bands of one rule and key to a single cluster slot, which is what makes multi-band consumption atomic. A `FIXED_WINDOW` band adds `:fw`, and a rule with a counter epoch adds `:epoch:` and the epoch in Base64url.

Every bucket has a second key with the settings of its band, `fluxgate:policy:` followed by the bucket key. A published rule has one more, which ends in `:revision` instead of the band label. A Redis ACL that lists key patterns needs both `fluxgate:bucket:*` and `fluxgate:policy:*`.

In shared Redis deployments, use tenant-specific rule set IDs or include a validated tenant identifier in custom key strategies. Do not trust tenant IDs from client headers until your application has authenticated and authorized them.

Bucket deletion is scoped: `deleteAllBuckets()` matches `fluxgate:bucket:*` only and `deleteBucketsByRuleSetId(id)` uses `RedisRateLimiter.bucketKeyPattern(id)` with glob metacharacters escaped, so a reload can never delete rule definitions stored under `fluxgate:ruleset:*`. Deletion uses `SCAN` + `UNLINK`, not `KEYS` + `DEL`, so a reset does not block a single-threaded Redis for O(N).

Redis URIs are logged as `host:port[/db]` only, by Control Support as `redis://host:port` — a URI of the form `redis://:password@host` is never logged in clear text. In a password, `/`, `?`, `#` and `@` must be percent-encoded (`%2F`, `%3F`, `%23`, `%40`). On Spring Boot 2.7 this also holds for an `@` in the user name, and the host name must not contain an underscore, because its Redis client, Lettuce 6.1, otherwise takes the rest of the password for the host. When FluxGate can tell that a part of the password would be taken for the host, it refuses the address with an error that shows no part of it. Both the Redis module (`RedisUriUtils.mask`) and the Spring starter go through the same masking; the starter previously had its own implementation that did not.

Redis Cluster integration tests are opt-in through the `redis-cluster-it` Maven profile so local unit tests remain deterministic. CI always enables the profile and fails when the cluster is missing.

## Rule Reload Pub/Sub Messages

The hot reload channel (`fluxgate.reload.pubsub.channel`, default `fluxgate:rule-reload`) is a **control-plane** channel. Anyone who can `PUBLISH` to it can influence the data plane, so treat write access to that Redis as equivalent to write access to your rate limit rules.

FluxGate hardens the consumer side:

- Messages carry an explicit schema `version` (currently `2`). An absent version is read as `1` for older publishers, and signed version 1 messages are accepted while `fluxgate.reload.pubsub.accept-legacy-signed` is `true` (the default). An unknown version is rejected.
- A message that is empty, broken JSON, a JSON array, or carries an unknown version is logged at WARN and **ignored**. It used to be treated as a full reload, which meant one malformed message wiped every bucket — an unauthenticated global rate limit bypass window.
- Two payloads are a deliberate full reload: the literal `*` and a JSON object with `{"fullReload": true}`. Everything else must name a rule set. Without a secret, any other plain text is taken as the id of one.
- Reload listeners run in a defined order, cache invalidation before bucket reset, and a failed invalidation skips the reset rather than resetting buckets against a stale cache.
- `AUTO` and `PUBSUB` strategies run a polling backstop (`fluxgate.reload.pubsub.backstop-polling-interval`, default `60s`), so a dropped message self-heals instead of leaving the data plane on stale rules indefinitely. It needs a `RuleCache`, which the starters create, and `0` turns it off.

Publishers are authenticated with a shared HMAC-SHA256 secret, and since 0.4 Pub/Sub never runs unsigned by default: without `fluxgate.reload.pubsub.secret` the data plane's `AUTO` strategy falls back to polling with a WARN and an explicit `PUBSUB` refuses to start, and the control-support notifier refuses to start without `fluxgate.control.secret`. With a secret, every unsigned, wrongly signed or stale message — the legacy `*` included — is logged at WARN and ignored. `fluxgate.reload.pubsub.allow-unsigned=true` / `fluxgate.control.allow-unsigned=true` restore the unauthenticated channel for development and log a WARN at startup; never set them in production.

A signature proves who published, not that Redis is private. Protect the channel at the infrastructure layer as well:

- Require Redis AUTH and use TLS (`rediss://`) for anything crossing a network boundary.
- Restrict network reachability of Redis to the application and control plane.
- Use Redis ACLs to limit `PUBLISH` on the reload channel to the control plane's user. The starters subscribe on `fluxgate.redis.uri`, the Redis of the buckets, so a dedicated Redis for the channel needs a `RuleReloadStrategy` bean of your own. A separate database number does not help, because Pub/Sub ignores it.
- Monitor `RuleChangeNotifierMetrics.getFailedNotifications()` — a rising count means the data plane may be running stale rules.

## Path Normalisation Limits and Proxy Responsibility

Include and exclude patterns, and the path patterns of rules, are matched against a normalised path, not the raw URI. What FluxGate normalises:

| Vector | Handled by FluxGate |
|--------|--------------------|
| Matrix parameters (`/api/users;x=1`) | Yes — removed. When they hold `%2F` or stand alone between two slashes (`/api/;x/users`), the path also counts with them, because an application with matrix variables reads it that way. `/login;returnUrl=%2Fhome` is then limited when only `/login` is excluded, so exclude `/login;*/**` too if you use such links |
| Percent-encoded characters (`%41` → `A`) | Yes — decoded |
| Dot segments (`/api/./users`, `/api/../admin`) | Yes — removed |
| **Percent-encoded** dot segments (`%2e%2e`, `%2E%2e`) | Yes — decoded first, then removed |
| Duplicate slashes (`/api//users`) | Yes — collapsed |
| Trailing slash (`/api/users/`) | Yes — stripped. Include patterns also see the path with the slash, so `/files/` and `/files/*` match `/files/` |
| Context path, also when it is not written plainly (`/shop;x/api/users`, `/x/../shop/api/users`) | Yes — normalised like the rest and removed, so matching is context-path independent |
| Undecodable path (malformed `%`), or one that ends above the root or outside the context path | Treated as **in scope**, not passed through raw |

This table is about the starters. The Envoy service (`fluxgate-envoy-extauth`) also decodes the path and removes a trailing slash. It answers 400 to a path with `%2e`, `%2f`, `%5c`, `;`, `\`, `//` or a dot segment.

Spring MVC looks for a controller with the path as the client wrote it. It keeps dot segments, and by default an encoded slash does not end a segment for it. `/api/../token` can reach a controller for `/api/{version}/token` with the version `..`, although the normalised path is `/token`. Since 0.7.0 the starters therefore also match the path as Spring MVC reads it. A request is limited when one of these paths falls under your patterns. Metrics, logs and events show the normalised path.

What FluxGate cannot fix:

- **Encoded slashes (`%2f`) and backslashes (`%5c`).** Whether `%2f` is a path separator is a servlet-container decision (`ALLOW_ENCODED_SLASH` in Tomcat, and it is off by default for good reason). FluxGate sees whatever the container decided, and any divergence between the container's mapping and the library's normalisation is a gap no amount of library code closes.
- **Ambiguity your proxy introduces.** A proxy that rewrites or re-encodes a path changes what the application sees.
- **Path matching of your own.** A servlet that reads the path itself, or a Spring MVC configuration with its own `UrlPathHelper` or `PathMatcher`, can see yet another path. If your configuration ignores upper and lower case, set `fluxgate.ratelimit.case-sensitive-patterns=false`. If it accepts suffixes, as Spring Boot 2.7 does with `spring.mvc.pathmatch.use-suffix-pattern=true`, add a pattern such as `/api/login.*`. If it has switched on matrix variables, write `/files/*` instead of `/files/{name}` or `/files/*.txt`, and `/files/**` instead of `/files/*/**`, because `/files/;a` and `/files/a;.txt` also reach the controllers behind such mappings. With `spring.mvc.servlet.path=/app` on Spring Boot 2.7 such an application also needs the proxy rules below: `/app;x%2Fapi%2Flogin` passes a limit on `/app/api/login`.

So, regardless of FluxGate's normalisation: **configure your reverse proxy to reject requests whose path contains `%2e`, `%2f`, `%5c` or a segment `.` or `..`, also one with a parameter (`/..;x/`).** That is a one-line rule in most proxies. With `server.forward-headers-strategy=framework`, let the proxy also remove `X-Forwarded-Prefix` from the requests of callers, because Spring takes this header for the context path.

Also prefer `exclude-patterns` that cannot be widened by a path trick — exclude `/actuator/**` rather than relying on a prefix — and remember that `/*` matches a single segment while `/**` matches any depth. Write an exclude pattern without a slash at the end. Write the mapping `/files/{*path}` as `/files/**`, because Ant patterns take `{*path}` for a single segment.

## Weighted Requests (`cost-header`)

`fluxgate.ratelimit.cost-header` lets a request declare how many permits it costs. That is not inherently dangerous — the caller is spending its own quota — but it is dangerous on a **shared** bucket.

- **Only expose it to authenticated, trusted callers.** An unauthenticated endpoint with a cost header is a lever for amplifying a single request into a full quota.
- **Never combine it with a shared scope.** On `GLOBAL`, or on `PER_IP` behind NAT or a corporate proxy, one caller can exhaust the bucket everyone else shares with a single expensive request.
- **`max-cost` must be positive.** `0` or less used to mean "unlimited permits per request"; with `cost-header` set it is now a **startup failure**, not a silent free pass. Pick a value that reflects your most expensive real endpoint, not a round number.
- **Prefer a server-side cost.** Compute the cost per endpoint in a `RequestContextCustomizer` or a custom `FluxgateRateLimitHandler` and ignore the header. The client then cannot get it wrong or lie about it.

## Data Protection in Metrics and Events

Two paths take request data out of the request and into storage. Both are opt-in, and both need a decision from you.

**`collect-headers` feeds a persistent store.** When it is on, allow-listed headers are copied into `RequestContext`, and `RequestContext` is handed to every `RateLimitMetricsRecorder`. `MongoRateLimitMetricsRecorder` writes it to MongoDB. So a header you allow-list is a header you have chosen to **store**. Credential headers such as `Authorization`, `Cookie` and `X-API-Key`, and the header named by `identity.api-key-header`, are never copied whatever the allow list says ([full list](docs/en/customization/request-context.md#header-collection)), but anything else you list will be.

**`fluxgate.mongo.event-collection` stores one document per decision of the limiter, also when no rule matches the request.** With the default include pattern `/**` that is every request of the application. Each carries `clientIp`, `userId` and an API key fingerprint — personal data and credential material — and also the endpoint, the collected headers and every attribute of the request context. It is not a complete audit trail. A request that the allow or deny list decides, whose rule set is missing, whose cost exceeds the capacity, or that gets no decision because Redis is down leaves no document, and when MongoDB cannot keep up, events are dropped with a WARN. Two consequences:

```yaml
fluxgate:
  mongo:
    event-collection: rate_limit_events
    event-retention: 30d        # TTL index on createdAt; 0 = no index, you manage retention
```

- **Set a retention period.** The default creates a 30-day TTL index named `createdAt_ttl`. `0` creates none, in which case you are responsible for expiry — and an old backup stays a breach for as long as it exists. An index that already exists keeps its period. To change the period or to stop the expiry, drop `createdAt_ttl` once and restart.
- **Decide whether you need the identifiers at all.** If you only want volumes and rejection rates, hash or omit `userId` and `clientIp` with a custom `RateLimitMetricsRecorder` and leave `event-collection` unset, because the built-in recorder keeps writing next to yours. Rate limiting works perfectly well without a per-caller audit trail.

**Metrics cardinality is also a data decision.** `fluxgate.metrics.include-endpoint=true` produces one time series per endpoint. Normalisation (`endpoint-normalization`, on by default) replaces numeric, UUID and 24-hex segments with `{id}`, which removes most identifiers from label values. `max-endpoint-tags` (default 1000) then caps the rest across **every** FluxGate meter, and an endpoint past the cap is tagged `endpoint="other"` rather than dropped, so a cardinality flood degrades the detail instead of the metric. The gauge `fluxgate.tokens.remaining` has one more limit: it is kept for at most that many pairs of rule set and endpoint. A `MeterFilter` remains behind that as defence in depth for custom recorders.

A path that carries an identifier in a shape normalisation does not recognise — an email address, a slug containing a customer name — still becomes a label. `include-endpoint` is on by default, so check your paths in a regulated environment and turn it off if they carry one.

## The In-Memory Limiter Is Not a Security Boundary

`fluxgate.ratelimit.mode=IN_MEMORY` and `fluxgate.ratelimit.fallback.mode=IN_MEMORY` are for a single instance, for development, and for riding out a Redis outage. Beyond the obvious "limits are per instance", there is a security-relevant property:

**Cache eviction resets tokens.** Buckets live in a bounded Caffeine cache (`fallback.max-buckets`). A bucket that is evicted because the cache is full starts full again. Expiry is harmless: a bucket is kept unused for at least its longest window, and by then it has refilled anyway. Combined with a **forgeable** identity scope, that is a bypass: a caller who can rotate `X-User-Id` creates enough distinct keys to evict its own throttled bucket, then comes back with a full one.

Mitigations, in order of effectiveness:

1. Do not use an in-memory limiter as your only defence on an endpoint that matters. It is a fallback, not a design.
2. Make the identity unforgeable — `identity.source=PRINCIPAL`, or a `RequestContextCustomizer` that reads the authenticated principal.
3. Size `max-buckets` above your realistic distinct-key count.

## Redis Bucket TTL and Long Windows

A token bucket or sliding window normally lives for its window plus 10% after the last request. Removing the old 24-hour cap made long windows work correctly, but a rule with a 30-day window would keep two Redis hashes per distinct key alive for 33 days — and identity keys are cheap to forge.

```yaml
fluxgate:
  redis:
    max-bucket-ttl: 7d     # upper bound for TOKEN_BUCKET and SLIDING_WINDOW
```

Seven days keeps long windows usable while bounding the memory an unauthenticated caller can pin down. The limiter warns once per rule whose window the cap shortens, so you will see it if a rule is affected. `FIXED_WINDOW` counters are exempt and live until their window ends, for a monthly quota up to a month.

If you raise it or use a long `FIXED_WINDOW`, do it deliberately, and **only for scopes whose cardinality you control** — `GLOBAL` is one key, `PER_USER` with an authenticated principal is bounded by your user count, `PER_IP` on a public endpoint is unbounded.

## Actuator Exposure

The health endpoint is the most commonly over-exposed part of a Spring Boot application, and FluxGate's indicator has something worth protecting.

```yaml
management:
  endpoint:
    health:
      show-details: when_authorized     # never `always` on a reachable endpoint
fluxgate:
  actuator:
    health:
      include-endpoint-details: false   # the default
```

- **`show-details: always` plus `include-endpoint-details: true` publishes reconnaissance** — internal Redis and MongoDB `host:port`, cluster node counts, and dependency failure messages. `include-endpoint-details` is `false` by default for exactly this reason; the payload then shows the status of each dependency without a cause, and the full message is logged at WARN where it belongs.
- **MongoDB URIs are logged as hosts and database only.** An address whose user name or password holds a `/`, `?` or `%` that is not percent-encoded is refused, because the driver takes a part of it for the host or the database. Still supply the URI through an environment variable, so that the value never appears in a committed configuration file.
- **Keep the actuator port and path off your public ingress.** `management.server.port` on a separate port is the simplest way.

## Local Development Compose Files

The files under `docker/` are labelled **local development only**. They publish every port on `127.0.0.1` and Redis runs without a password, which is acceptable only because of that loopback binding. Do not reuse them as a production topology, and do not change the bindings to `0.0.0.0` on a shared host.

## FluxGate Studio

[FluxGate Studio](https://github.com/OpenFluxGate/fluxgate-studio) is a separate repository. It writes the rules this library enforces, so its authorization boundary is part of your rate limiting boundary. Before exposing it, follow its [production checklist](https://github.com/OpenFluxGate/fluxgate-studio#production-checklist). Write access to the reload channel is write access to every bucket, so give Studio its own Redis user.

Report a vulnerability in Studio privately in that repository ("Security" tab → "Report a vulnerability"). A defect in a library SPI belongs here.

## Operational Signals

Monitor `/actuator/health/fluxgate` for `DEGRADED`, `dependencyIssues=true`, `failureBehavior`, and `missingRuleBehavior`. `DEGRADED` answers HTTP 503 by default, so a load balancer that probes this endpoint takes the instance out of rotation while Redis or MongoDB is down. `fluxgate.actuator.health.degraded-http-status` changes the code; `0` leaves the mapping to Spring Boot, which answers 200. Without `management.endpoint.health.show-components: always` a probe that does not log in gets 404 from this address; `/actuator/health` works without it.

Monitor `fluxgate.limiter.failures` and alert on:

| `action` tag | Meaning |
|--------------|---------|
| `fail_open` | Requests are passing through unlimited. Alert on any non-zero value in production |
| `fail_closed` | Requests are being rejected because a dependency is down. Treat as a dependency incident |
| `fallback_in_memory` | Limits are currently enforced per instance, not globally |

The packaged [`docker/prometheus/fluxgate-alerts.yml`](docker/prometheus/fluxgate-alerts.yml) contains ready-made rules for these signals.

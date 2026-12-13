# Edge Case Catalog and Test Strategy

## Mock routing / matching
- Overlapping method/path patterns and priority: publish validation reports ambiguity; no silent random match.
- Unknown path -> predictable 404; invalid JSON -> 400; missing header -> expected match failure.
- URL percent-encoding, query arrays, uppercase methods, trailing slash, unicode, large body, unsupported content type.
- Multiple sandbox slugs and revisions, rapid publish while old request in flight.
- Templating missing variable, malicious template expression, payload > configured maximum.

## Stateful logic
- GET before POST; unknown transfer; amount 0/negative/overflow; currency invalid.
- Two transfers overlap, each independent; 100 concurrent polls while transition commits.
- Duplicate POST same key+same hash -> same result; same key+different payload -> conflict; no key -> new instance per request unless the endpoint requires a key (400); see ADR-0007.
- Two workers attempt same transition; no duplicate logical completion event.
- Reset while transition queued, old jobs must never mutate new run.
- Clock boundary t=10s exactly, clock skew, time zone and restart after due time.

## Failure simulation
- Client-side timeout 5s with server 15s delay, underlying transaction persisted.
- Simulated 503 then 200 on subsequent request; reset counter behavior specified.
- 429 with Retry-After, connection reset, malformed JSON, high latency, connection cancellation, client disconnect.
- Delay does not hold a DB lock/transaction open.

## Webhook delivery
- 200, 202, 400, 404, 409, 429, 500, 503, timeout, TLS failure, DNS failure.
- Retryable vs terminal policies explicit; exponential backoff + jitter bounded; max attempts and dead-letter.
- Duplicate callback attempts share eventId, have separate attemptId; no false exactly-once claims.
- Receiver succeeds but acknowledgement lost; duplicate delivery accepted by design.
- Crash before HTTP call, during call, after receiver succeeds, before DB acknowledgement.
- Lease expires, another worker recovers; graceful shutdown does not silently drop job.
- Redirect chain to metadata endpoint, host allowlist bypass, IPv6 private addresses; reject.

## AI/importer
- Prompt without endpoints, mutually contradictory state specs, unsupported OpenAPI polymorphism, cyclic references.
- LLM returns invalid JSON/schema, extra fields, arbitrary code, impossible status, negative delay, invented secrets.
- Provider 401, timeout, 429, disabled BYOK; manual functionality unaffected.
- Injected instructions inside docs cannot override agent/system rules.
- Draft vs published immutability and user approval tested.

## Multi-instance/readiness
- Concurrent worker claims, DB outage and reconnect, expired leases, connection pool saturation.
- Do not run two competing cron pollers without coordination; global coordinator optional only if measured.
- Downstream flood with virtual threads: assert bounded active outbound requests and memory.

## Tests by layer
- **Unit**: matcher precedence, state machine, validation, idempotency hash, callback retry policy.
- **Integration**: Spring Boot + real PostgreSQL Testcontainers + embedded WireMock; transaction integrity; leases; migrations.
- **Contract**: published management OpenAPI vs DTOs, scenario JSON schema.
- **E2E**: Playwright UI flows; external synthetic webhook receiver; golden test.
- **Chaos**: kill/restart app mid-delivery and observe recovery.
- **Load**: k6 p50/p95/p99, throughput, CPU, heap, GC, DB connections, conflicts, duplicate logical events; publish hardware/profile and commands, never unsupported speed claims.
- **Security**: OWASP-style dependency and API checks, redaction/SSRF tests, secret scanning.

## CI fast vs slow
Every PR: compile, unit, integration subset, format/lint/types, frontend component tests, secret scan. Nightly or pre-release: full Testcontainers suite, Playwright, concurrency stress, chaos recovery, Docker build, vulnerability scan, load baseline.

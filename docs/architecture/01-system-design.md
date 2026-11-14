# System Architecture (MVP)

## Baseline
Monorepo, modular monolith. A single Spring Boot JVM hosts the management API, WireMock-backed mock listener and durable callback worker; one React/Vite static bundle is served by Spring at management UI path. PostgreSQL is separate. No RabbitMQ, Redis or Kubernetes required for MVP.

```text
Browser --> :8080 UI (static React) + /api management
Target application --> :8081 /s/{sandboxSlug}/... mock listener
Spring Boot modules:
  sandbox + revision | endpoint/contract | scenario/compiler | runtime/instance
  execution/trace | delivery/outbox | ai/generator | security | shared
                       |
                    PostgreSQL
                       |
                 durable due jobs
                       |
          bounded outbound HTTP webhook client --> configured receiver
```

## Request paths
- Management: `GET /`, `GET /api/v1/sandboxes`, `/api/v1/...`. Auth/private network, must NEVER expose unrestricted public management.
- Mock traffic: `http://localhost:8081/s/{slug}/...`; route sandbox prefix first, then WireMock match and scenario executor. Independent port/listener with its own ingress policy.
- In production behind Traefik, prefer distinct hostnames for UI/admin and mock traffic; don't mistakenly require dashboard auth on mock endpoint requests.

## Critical ownership boundaries
- Domain database is authoritative for sandbox revisions, entity instances, run state, outbox and audit events.
- WireMock is a **request matching and HTTP response primitive**, not the authoritative domain state store. Its own global scenario state does not satisfy per-transfer-instance isolation.
- Spring AI generates only draft definitions. Compiler validates and translates published definition to deterministic runtime configuration.
- Frontend never directly talks to DB or provider keys.

## Data and control planes
Control plane: create/edit/publish, AI draft, replay, trace inspection. Data plane: mock HTTP ingress, state lookup/mutation, simulation delays and delivery processing. They coexist initially but are logically separated and could be independently deployed after measurable scale need.

## Runtime requirements
1. Match sandbox and published revision (requests already in flight bind to fixed revision).
2. Match endpoint deterministically with explicit priority rules; reject ambiguous route configurations at publish.
3. Resolve or create per-entity simulation instance; handle idempotency key atomically.
4. Persist domain state, transition schedules and events in one transaction when required.
5. Render response using whitelisted variables, no arbitrary templates/scripts; delay outside DB transactions.
6. Store request/response metadata and redacted payload subject to configurable retention and size limit.
7. Workers claim eligible transitions and callbacks with lease/backoff; ensure crash recovery.

## Reliability semantics
At-least-once callback attempts, not exactly-once external effects. An attempt may succeed remotely and then worker crash before acknowledging success; retry can duplicate delivery. Maintain stable eventId + unique attemptId. Receivers dedupe by eventId.

## Alternatives and why deferred
- Separate Java and Node production containers: unnecessary because Vite output is static.
- Next.js: not required for authenticated SPA workspace, adds Node runtime if SSR used.
- Kafka/RabbitMQ: extra ops without MVP need; PostgreSQL outbox/queue sufficient within limits.
- Redis state cache: risks invalidation; DB-first correctness before optimization.
- Microservices: too much operational surface for first user value.

## Performance principles
Use virtual threads selectively for blocking I/O delivery. Limit concurrent outbound calls with semaphore plus bounded claim batch/admission; tune HTTP connection pool and DB pool. Never equate number of virtual threads with unbounded downstream capacity. Keep CPU-intensive AI parsing/validation bounded separately. Benchmark and tune before promises.

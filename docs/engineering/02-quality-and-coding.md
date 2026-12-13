# Engineering Standards and Quality Gates

## Java/Spring
- Modern Java LTS, explicit tested version; Maven wrapper, formatter/Checkstyle or Spotless, JUnit 5, Spring Boot tests, Testcontainers.
- Package-by-feature (`mocks`, `ai`, `outbound`, `activity`, `shared`); controllers map requests, services coordinate, domain owns invariant.
- Java records for immutable data carriers, interfaces where behavior substitution exists, sealed hierarchies for closed event variants; do not over-abstract.
- Constructor injection, explicit validation, non-null invariants, typed enums, structured errors; no reflection magic or unbounded async tasks without justification.
- `@Transactional` service boundaries short; never execute blocking network I/O inside DB transaction. Use DB constraints as final correctness defense.
- Use virtual threads for appropriately bounded I/O workloads; configure downstream and DB pools separately; no thread-local assumptions across async contexts without verification.
- Every concurrent change includes race/crash/retry correctness tests; no `synchronized` as a substitute for cross-process locking.

## TypeScript/React
- TypeScript strict, ESLint, Prettier, Vitest/React Testing Library, Playwright.
- Functional React components and hooks, TanStack Query for server state, TanStack Router for URL routing. Avoid copying server DTO types manually when generated client is feasible.
- Zod/schema validation for untrusted response and form inputs; never duplicate authoritative domain rules on client.
- Use shadcn/Radix primitives, semantic design tokens, full keyboard states; no arbitrary utility-class explosion or visual inconsistencies.
- Load/error/empty/success states for every API interaction; no fabricated metrics or inert controls.

## Database and migration
- Flyway versioned migration, PostgreSQL explicit constraints/indexes, transactional migration where possible.
- Include migration tests on empty and existing schema, query plans for high-cardinality workloads, retention and backup planning.
- Avoid stringly typed status and orphan records; conditional transitions and unique idempotency constraint enforced by DB.

## Logging/metrics
- Structured logs with `requestId`, mock id, session key and job id where they apply; never raw Authorization, cookies or secrets.
- Micrometer metrics: ingress p50/p95/p99, throughput, worker queue depth, attempts, lease recovery, error rates, DB pool pressure, heap/GC; JFR for profiling.
- Events represent facts; don't claim planned action happened until observed. Bounded cardinality labels.

## Pull request gates
- Small enough to review; no unrelated changes; include clear test result logs and migration/security impact.
- Backend: `./mvnw -q verify` or equivalent after scaffold; formatting; Testcontainers integration subset.
- Frontend: `bun run check:api`, `bun run check:contrast`, `bun run lint`, `bun run typecheck`, `bun run test`, `bun run build`.
- Compose smoke, contract diff, secret scan. For UX change: screenshot/evidence and keyboard check. For race change: repeatable concurrent test.
- No merging with known failing checks. Mark unavailable checks truthfully.

## Performance guardrails
Benchmark before optimization. Document baseline, hardware, load profile, JVM flags, concurrency, p50/p95/p99, throughput, CPU, memory and error rates. Never call arbitrary number of threads 'scalable' without limits.

## License / dependencies
Apache-2.0 (ADR-0004). Keep license headers, attribution and dependency license scan. Pin versions and monitor vulnerabilities (Dependabot, Trivy on release images, ADR-0019). Never copy third-party branding/screenshots/code without compliance.

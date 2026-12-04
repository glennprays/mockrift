# MVP Release Readiness Checklist

- [ ] License and trademark/domain usage reviewed; no false claim of availability.
- [ ] Java, Spring Boot, Spring AI and WireMock versions locked and integration tested.
- [x] Production image non-root (uid 1001) with digest-pinned base images, lockfile and a secret-free build context (P4-02; verified by `docker image inspect`).
- [ ] Image vulnerability scan; SBOM/dependency licenses (deferred until UI redesign).
- [ ] Frontend assets served by backend; SPA fallback scoped correctly; mock listener separate.
- [ ] Compose deploy works from fresh machine and persists Postgres across restarts.
- [ ] Migrations tested with existing DB, rollback/recovery approach documented.
- [x] Management access restricted (optional bearer token, fail-closed non-loopback bind); mock data plane access explicitly controlled (`MockriftAccessTests`, `AdminTokenBindEnforcerTests`).
- [x] SSRF, redirects, IPv6, metadata-IP callback tests pass (`MockriftCallbackTests`, `CallbackHostPolicyTests`); AI-chat DNS-rebinding/redirect residuals documented in the threat model.
- [x] Secrets redacted in request logs and admin-token output (`MockriftRequestLogTests`, `MockriftAccessTests`); sensitive uploads require explicit consent (ADR-0010).
- [x] Deterministic replay, idempotency and per-instance state isolation tested (`MockriftStatefulTests`, `MockriftIdempotencyTests`).
- [ ] Duplicate callback, worker crash and lease recovery tested with real DB.
- [ ] Backpressure limits; bounded jobs, request sizes, response delays and retention.
- [ ] API contracts/versioned definition export validated; docs and curl examples accurate.
- [x] JUnit/Testcontainers and `make golden` end-to-end flow green (Playwright and accessibility keyboard pass not done).
- [ ] Observability, readiness, graceful shutdown, backup/restore documented (backup/restore deferred until UI redesign).
- [ ] Conventional Commits + incremental reviewed PRs; `dev -> main` release PR (deferred until UI redesign).
- [ ] Semver git tag from main, changelog and image by SHA; release notes with known limits (deferred until UI redesign; known limits are in README `## Limits`).

# MVP Release Readiness Checklist

- [ ] License and trademark/domain usage reviewed; no false claim of availability.
- [ ] Java, Spring Boot, Spring AI and WireMock versions locked and integration tested.
- [ ] Production image non-root and minimal; image vulnerability scan; SBOM/dependency licenses.
- [ ] Frontend assets served by backend; SPA fallback scoped correctly; mock listener separate.
- [ ] Compose deploy works from fresh machine and persists Postgres across restarts.
- [ ] Migrations tested with existing DB, rollback/recovery approach documented.
- [ ] Management access restricted; mock data plane access explicitly controlled.
- [ ] SSRF, redirects, DNS rebinding, IPv6, metadata-IP callback tests pass.
- [ ] Secrets redacted in logs/traces/AI; sensitive uploads require explicit consent.
- [ ] Deterministic replay, idempotency and per-instance state isolation tested.
- [ ] Duplicate callback, worker crash and lease recovery tested with real DB.
- [ ] Backpressure limits; bounded jobs, request sizes, response delays and retention.
- [ ] API contracts/versioned definition export validated; docs and curl examples accurate.
- [ ] JUnit/Testcontainers/Playwright golden test green; accessibility keyboard pass.
- [ ] Observability, readiness, graceful shutdown, backup/restore documented.
- [ ] Conventional Commits + incremental reviewed PRs; `dev -> main` release PR.
- [ ] Semver git tag from main, changelog and image by SHA; release notes with known limits.

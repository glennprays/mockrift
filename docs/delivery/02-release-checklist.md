# Release Readiness Checklist (v0.1.0)

Checked items have evidence in the named tests, ADRs or commands. Unchecked items are still open; do not tick them
without running the check.

- [ ] Naming and trademark reviewed (D-010 in `docs/decisions/OPEN_DECISIONS.md`); no false claim of availability.
- [x] License settled: Apache-2.0 (ADR-0004), stated in `LICENSE`, `apps/server/pom.xml` and `apps/web/package.json`.
- [x] Java, Spring Boot, Spring AI and WireMock versions locked (ADR-0003, `apps/server/pom.xml`) and covered by `./mvnw -q verify` in CI.
- [x] Production image non-root (uid 1001) with digest-pinned base images, lockfile and a secret-free build context (`infra/docker/Dockerfile`, `.dockerignore`).
- [ ] Image vulnerability scan and SBOM on a published image. The pipeline exists (`.github/workflows/container.yml`, ADR-0019); it has not run because no `v*` tag exists yet.
- [x] Frontend assets served by the backend; the mock listener is a separate port (`MockriftApplicationTests`, `MockriftListenerV2Tests`).
- [x] Compose deploy from a fresh volume, restart with a state change due, persisted webhooks (`make golden`, local only).
- [x] Migrations tested on an existing database: V18 upgrade run end to end on synthetic legacy data (see `.agent/CURRENT_STATE.md`). Rollback is a restore of the pre-upgrade backup.
- [x] Management access: team password, CSRF, API tokens, admin token, fail-closed non-loopback bind (`MockriftSessionTests`, `MockriftAccessTests`, `AdminTokenBindEnforcerTests`, `MockriftLoginRateLimitTests`).
- [x] Webhook SSRF guard: default-deny hosts, no redirects, connect-time address check (`CallbackHostPolicyTests`, `MockriftWebhooksV2Tests.blockedHostsAreRefusedOnSaveOnRecordCreationAndAtDialTime`). The AI base-URL DNS-rebinding window is documented in the README.
- [x] Secrets kept out of logs and responses: access key and signing secret shown once, hashed or encrypted at rest (`MockriftListenerV2Tests`, `MockriftWebhooksV2Tests`, `SecretCipherTests`, `SecretStartupTests`).
- [x] Per-session state isolation, idempotency and scenarios (`MockriftResourcesTests`, `MockriftScenarioTests`, `MockriftCiApiTests`).
- [x] Duplicate delivery, worker crash and lease recovery against a real PostgreSQL (`MockriftWebhooksV2Tests`: retries, expired lease, parallel workers).
- [x] Request size caps and log retention (`MockriftBodySizeTests`, `RequestBodySizeFilterTests`).
- [x] Agent approvals: nothing runs before a decision, one writer per conversation (`MockriftAgentTests`, ADR-0018).
- [x] Management contract matches the implementation (`MockriftApplicationTests`, `bun run check:api`).
- [x] Backup and restore documented (`docs/architecture/06-deployment-and-operations.md`). A restore drill has not been run.
- [ ] Playwright end-to-end and keyboard accessibility pass in CI (manual browser checks only so far).
- [x] Release flow defined: label-driven tag on `main`, GitHub Release, GHCR image by semver and SHA (ADR-0019). `CHANGELOG.md` has the `0.1.0` entry.
- [ ] First tag `v0.1.0` cut from `main` and the image pulled and started from GHCR.

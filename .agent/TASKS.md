# Prioritized Task Ledger

Status values: `TODO`, `IN_PROGRESS`, `BLOCKED`, `DONE`. Update status only with evidence; record PR/commit.

| ID | Status | Phase | Slice | Acceptance criteria | Dependency |
|---|---|---|---|---|---|
| P0-01 | DONE | 0 | Verify Java/Spring/WireMock/Spring AI compatibility | Document pinned tested versions; basic boot integration test — pins in ADR-0003; boot test green (`./mvnw verify`, 5/5) 2026-11-14 | none | PR #2 |
| P0-02 | DONE | 0 | Initialize repo, main/dev branches, protections | Protected main/dev (ruleset `protect-main-dev` active 2026-11-14), templates; CI placeholder N/A (deferred to P0-04/Phase 4) | none | PRs #1, #2 |
| P0-03 | DONE | 0 | Scaffold server, web and Compose | UI + health API + PostgreSQL start from documented command — verified end-to-end 2026-11-14 (`make up` + curl battery + browser check) | P0-01 | PR #2 |
| P0-04 | TODO | 4 | CI quality gates | GitHub Actions workflows run server verify + web lint/typecheck/test/build on PR (deferred from Phase 0 per user decision 2026-11; local documented verification replaces it until then) | P0-03 |
| P1-01 | DONE | 1 | Sandbox CRUD and published revisions | Isolated sandboxes, immutable published revisions — `./mvnw verify` green (CRUD/ETag-412/publish-immutable/422-shape) 2026-11-15 | P0-03 | PR #5 |
| P1-02 | DONE | 1 | Mock HTTP routing and response | method/path/headers/body match; status/header/body/delay; 404 fallback — boot tests curl 8081 (match, precedence, fallback, delay, republish, archive) 2026-11-15 | P1-01 | PR #6 |
| P1-03 | DONE | 1 | Request execution event log | Redacted, correlated request+response events persist — Authorization-absence + truncation + filter tests green; UI log with pagination 2026-11-15/16 | P1-02 | PRs #7, #8 |
| P2-01 | DONE | 2 | Per-instance state machine | Two distinct transfers never share state; deterministic transitions — server `./mvnw verify` 61/61 (fake-clock boundary, isolation, 8-worker concurrency), web `make test-web` 45/45, manual e2e incl. restart and browser check (editor → publish → playground → Instances tab PROCESSING → SUCCESS live) 2026-12-03; both suites re-run green on merged `dev` | P1-02 | PRs #11, #12 |
| P2-01a | DONE | 2 | Idempotency-Key on create endpoints | same key+request -> one instance, same response; different request -> 422; in-flight -> 409; required missing -> 400 - server `./mvnw verify` 74/74, manual e2e | P2-01 | PR #14 |
| P2-02 | DONE | 2 | Durable callback outbox & leasing | Callback survives restart; parallel workers avoid double claim - server `./mvnw verify` 102/102 (outbox atomicity, lease recovery, 8-worker no double claim, lost-lease write dropped, SSRF guard), manual e2e incl. restart 2026-12-03; Deliveries tab + signing-secret form, web 52/52, browser check | P2-01 | PRs #15, #16 |
| P2-03 | DONE | 2 | Fault profiles and reset | timeout/503/duplicate callback replay with reproducible seed - server `./mvnw verify` 131/131, web `make test-web` 64/64; manual e2e on `make up` and browser check done 2026-12-03 (import file/paste/URL, 503 then 202, reset seed 42/777, fault editor, CORS hint); also delivers JSON/YAML import (Mockrift + OpenAPI 3 subset) and export | P2-02 | PR #17 |
| P3-01 | DONE | 3 | AI schema generation | Prompt -> typed draft -> validation -> human approval -> publish — server `./mvnw verify` 148/148 (SecretCipher, AiOutputParser, MockriftAiTests 9, MockriftAiDisabledTests 1 against an in-process fake provider), web `make test-web` 74/74; live-provider manual e2e NOT run (needs the owner's key via Settings UI) | P1-01 | PR #19 |
| P3-02 | DONE | 3 | Basic OpenAPI import | Supported subset imported, unsupported constructs reported — importer: `ImportExportTests.importsOpenApiWithWarningsAndPointers` + `OpenApiImporterTests` (P2-03); AI enrichment of an imported draft: `MockriftAiTests` enrich cases (4 new), server 152/152, web 78/78; D-008 recorded (ADR-0009) | P3-01 | PR #20 |
| P3-03 | TODO | 3 | AI evaluation suite | 20 synthetic prompts with semantic assertions against a mocked provider; manual live run | P3-01 |
| P4-01 | TODO | 4 | End-to-end golden flow | Payment example passes across restart, duplicate and timeout scenarios | P2-03, P3-01 |
| P4-02 | TODO | 4 | Security hardening + docs + release | SSRF/redaction/access test; reproducible Docker image; documented limits | P4-01 |

Task schema: ID, objective, owner, branch, tests, PR link, last verified timestamp, blockers. Add details in issues, not by inflating this table.

# Session Handoff — overwrite only after completing a session

Earlier session logs (P2-01 through P2-02) are in git history of this file; durable facts live in `CURRENT_STATE.md` and the ADRs.

## Session
Date: 2026-12-03. Delivered P2-03 (PR #17, merged as d434968 on `dev`), then moved the project to the homelab.

## Where things stand
- `dev` @ d434968. Done: P0-01..03, P1-01..03, P2-01, P2-01a, P2-02, P2-03. Remaining: P3-01, P3-02, P4-01, P4-02, P0-04 (CI, deferred to Phase 4).
- P2-03 (ADR-0009): fault profiles (sequence/probability, seeded), run seed + `POST /runs/reset`, duplicate callbacks, JSON/YAML import (Mockrift + OpenAPI 3 subset; file/paste/URL fetched by the browser) and export. Gates: server `./mvnw verify` 131/131, web `make test-web` 64/64, manual e2e and browser check done.
- Not built (deliberately): run event timeline (planned vs actual events, `execution_events`) — no ledger row yet, add one if wanted.

## Next action: P3-01 AI schema generation
Blocked on the user's answer to D-006 (`docs/decisions/OPEN_DECISIONS.md`): default AI provider and secret storage. Already decided in the repo: Spring AI (`spring-ai-starter-model-openai` 2.0.2 in `pom.xml`, switched off by `spring.ai.model.chat=none`), AI only creates drafts, never consulted per mock request (ADR-0002), keys stay server-side and encrypted, explicit consent before a prompt leaves the machine.
Proposed shape (not approved): `DraftGenerator` interface in `dev.mockrift.ai` with a Spring AI implementation and a fake for tests; model output must pass `DefinitionValidator` before it becomes a draft revision; human reviews and publishes; failure cases from `docs/architecture/05-edge-cases-and-tests.md` (invalid JSON, extra fields, 401/429/timeout, BYOK disabled — manual editing must keep working). Ask the user which provider to target; the OpenAI starter also works with any OpenAI-compatible base URL.
P3-02 (OpenAPI import) is largely delivered by P2-03; decide whether its acceptance criteria are met before planning it. D-008 (supported OpenAPI subset) is answered in practice by `OpenApiImporter` (3.0/3.1, GET/POST/PUT/PATCH/DELETE, lowest 2xx, example or schema-generated sample, warnings for the rest); record it in `OPEN_DECISIONS.md`.

## Homelab environment (`ssh homelab`, Ubuntu 24.04, user `glenn`, repo at `~/projects/mockrift`)
- Java 25 (Temurin) in `~/.local/jdk`, Bun 1.4.2 in `~/.bun`, Docker Compose v5.8.1 user plugin; `JAVA_HOME`/`PATH` are in `~/.bashrc` (new shell or `source ~/.bashrc`). Maven deps resolved, web deps installed, `.env` copied (mode 600, not in git).
- Verified there: web typecheck + 64/64 tests; server `DefinitionValidatorTests`, `OpenApiImporterTests`, `MockriftFaultTests` green (fault tests need Docker/Testcontainers, ~215 s). Full `./mvnw verify` and `make up` NOT yet run there.
- Not checked: `gh auth status` on the homelab.
- If a tool starts a background process over ssh, detach it (`setsid nohup … </dev/null >log 2>&1 &`) or the ssh call hangs.
- The old Mac (`/Users/glennpray/projects/mockrift`) had a nearly full disk; Docker images/volumes there were not pruned.

## Risks
See CURRENT_STATE "Known risks". Fault counters advance even if a later step fails; probability reproducibility covers sequential per-endpoint request order only (ADR-0009).

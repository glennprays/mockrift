# ADR-0003: Phase 0 Version Matrix and WireMock Embedding

Status: **Accepted** (evidence gate: P0-01 boot test, see Test/evidence)  
Date: 2026-11-14  
Owners: glennprays

## Context and problem

D-001 blocked the scaffold: which Java / Spring Boot / Spring AI / WireMock combination is actually compatible today? The kickoff pack assumed "Java 21 LTS, pins pending verification" and predates the Spring Boot 4 GA line. Guessing versions here risks an unmaintainable baseline.

## Decision

Pins for Phase 0 (this file is the lock; `apps/server/pom.xml` is the machine-readable copy):

| Component | Pin | Notes |
|---|---|---|
| Java | 25 LTS (Temurin) | first-class support in Boot 4 |
| Spring Boot | 4.1.2 | latest GA parent (`spring-boot-starter-parent`); 4.2.0 rejected, RC only |
| Spring AI | 2.0.2 GA via `spring-ai-bom` | starter `spring-ai-starter-model-openai`; 2.1.0 rejected, RC only; disabled in Phase 0 via `spring.ai.model.chat=none` |
| WireMock | 3.13.2 `org.wiremock:wiremock-standalone` | embedded in the Boot JVM as a managed bean; 4.0.0 rejected, beta |
| PostgreSQL | `postgres:18-alpine` | dev Compose + Testcontainers; 17-alpine documented fallback |

## WireMock embedding rationale and Jetty analysis

`wiremock-spring-boot` 4.4.3 was rejected: it is a test-scope integration that wires WireMock into the application's own Jetty server, and the Jetty 12 server-alignment friction is the subject of wiremock/wiremock-spring-boot#137. Mockrift's mock listener is a production runtime component (the product's core), not a test fixture, so that starter's scope is wrong regardless.

Instead: the app runs a Tomcat-default Boot 4 web server, and the shaded `wiremock-standalone` jar — which bundles its own Jetty — is embedded as a `WireMockServer` bean on port 8081. No Jetty classes compete on the application classpath (Boot web starter brings Tomcat; nothing brings Jetty), so the #137 failure mode cannot occur. The standalone jar adds its bundled Jetty to the runtime artifact; the size cost is accepted for the single-image posture of ADR-0001.

## Alternatives and trade-offs

- **Java 21 LTS**: safe but older; Boot 4 supports Java 25 first-class and Mockrift is greenfield — no migration debt justifies the older LTS.
- **Spring Boot 3.5.x**: more third-party tutorial material, but starts the project one major version behind with a forced migration later.
- **Spring AI 2.1.0 / WireMock 4.0.0-beta**: release-candidate/beta risk for zero capability need in Phase 0.
- **wiremock-spring-boot starter**: rejected above — test-scope only, Jetty 12 friction, wrong lifecycle owner.

## Consequences, risks and migration

- Pins are re-verified at each phase start; a bump is a PR touching `pom.xml` plus this ADR.
- `spring.ai.model.chat=none` is the Phase 0 disable switch for the AI starter; if the property name drifted in 2.0.x, the P0-01 boot test fails fast and the exact mechanism is corrected here before the scaffold merges. If the starter still refuses to boot without a provider key, the fallback is keeping only `spring-ai-client-chat` on the classpath and recording the deviation here and in `.agent/CURRENT_STATE.md`.
- WireMock standalone shades its Jetty; if a future dependency introduces its own Jetty, classpath friction returns — visible immediately in the P0-01 boot test.

## Test/evidence of suitability

P0-01 integration test (`MockriftApplicationTests`, branch `feat/000-phase0-scaffold`): boots Boot 4.1.2 with all pins, real PostgreSQL via Testcontainers, asserts the health endpoint, actuator `db: UP`, WireMock listener 200/404 behavior, and startup with `spring.ai.model.chat=none`. Command output is recorded in that PR and `.agent/CURRENT_STATE.md`.

## Related PR/issues

- Resolves D-001; confirms D-004 defaults (8080/8081, `/s/{slug}`) per `docs/architecture/03-api-contracts.md`.
- Builds on ADR-0001 (modular monolith), ADR-0002 (AI drafts only, never on the mock path).

## Amendment 2026-12-14: Spring Boot 4.2.0, Spring AI 2.1.0, Maven 3.10.3

Both lines reached GA. Pins now: Spring Boot 4.2.0 (Spring Framework 7.1, Spring Security 7.2, Flyway 12.11), Spring AI
2.1.0 via `spring-ai-bom`, Maven wrapper 3.10.3. Java 25, WireMock 3.13.2 and PostgreSQL 18 are unchanged; Java stays on
the 25 LTS line (a Temurin 27 build image was declined).

Spring AI 2.1 adds an OpenAI "decision" model whose autoconfiguration is on by default and fails startup without an
API key. `spring.ai.model.decision=none` joins the other `none` switches in `application.yml`; Mockrift's agent uses
its own provider adapters, not Spring AI models. The explicit `json-schema-validator` pin was removed earlier because
it overrode the version Spring AI needs.

Evidence: the full server suite on the bumped pins (see the PR that carries this amendment).


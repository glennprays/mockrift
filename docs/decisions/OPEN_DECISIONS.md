# Open Decisions — Must Confirm Before Treating as Locked

| ID | Question | Recommended default | Importance |
|---|---|---|---|
| D-001 | Java/Spring AI/WireMock tested version set? | Java 21 LTS; current compatible Spring Boot/Spring AI/WireMock pins verified in Phase 0 | BLOCKING before scaffold |
| D-002 | Open-source license? | Apache-2.0 or MIT after checking dependency/license implications | BLOCKING before publication |
| D-003 | Local-only MVP or public demo? | Local/private self-hosted only | BLOCKING for security |
| D-004 | Mock URL routing model? | Distinct port 8081 + `/s/{slug}` prefix | Important |
| D-005 | Simulated-clock semantics? | Real clock production, injectable/fake clock tests; GET returns committed state | Important |
| D-006 | Default AI provider and secret storage? | BYOK optional; encrypted backend storage, explicit consent | Important |
| D-007 | Auth for local/private management? | Loopback bind for local; explicit auth for any non-loopback | Important |
| D-008 | Supported OpenAPI subset? | OpenAPI 3.x basic operations/schemas, report unsupported features | Important |
| D-009 | Callback to localhost/private addresses for local tests? | explicit opt-in + allowlist limited to trusted local receiver; never unrestricted default | Security-critical |
| D-010 | Naming/trademark clearance? | Mockrift is a working name, not a legal clearance | Before public launch |

Agents may propose an ADR but must not silently declare a blocking decision final. Record chosen decision and its reason before implementation based on it.

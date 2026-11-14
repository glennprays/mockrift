# Open Decisions — Must Confirm Before Treating as Locked

Resolved decisions (D-001, D-002, D-003, D-004, D-007) are recorded in ADRs and excluded from the open table below; see `ADR-0003-phase-0-version-matrix.md` (D-001, D-004), `ADR-0004-license-apache-2.md` (D-002), `ADR-0005-local-only-defaults.md` (D-003, D-007).

| ID | Question | Recommended default | Importance |
|---|---|---|---|
| D-005 | Simulated-clock semantics? | Real clock production, injectable/fake clock tests; GET returns committed state | Important |
| D-006 | Default AI provider and secret storage? | BYOK optional; encrypted backend storage, explicit consent | Important |
| D-008 | Supported OpenAPI subset? | OpenAPI 3.x basic operations/schemas, report unsupported features | Important |
| D-009 | Callback to localhost/private addresses for local tests? | explicit opt-in + allowlist limited to trusted local receiver; never unrestricted default | Security-critical |
| D-010 | Naming/trademark clearance? | Mockrift is a working name, not a legal clearance | Before public launch |

Agents may propose an ADR but must not silently declare a blocking decision final. Record chosen decision and its reason before implementation based on it.

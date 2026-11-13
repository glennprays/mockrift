# ADR-0004: Apache-2.0 License

Status: **Accepted**  
Date: 2026-11-14  
Owners: glennprays

## Context and problem

D-002 blocked publication: an open-source, self-hosted tool needs a license before any code is public. The dependency set (Spring Boot, WireMock, Spring AI — all Apache-2.0) constrains the sensible choice.

## Decision

Apache-2.0 for the entire repository. Canonical license text lives in `LICENSE` at the repo root.

## Alternatives and trade-offs

- **MIT**: shorter and familiar, but carries no explicit patent grant; Apache-2.0 matches the dependency stack's attribution and patent posture exactly.
- **GPLv3 family**: copyleft discourages the intended self-hosted/embedding adoption model.

## Consequences, risks and migration

- Contributors license under Apache-2.0 implicitly; a CLA/DCO process is deferred until external contribution exists.
- A `NOTICE` file is deferred until a distribution actually requires attribution notices.

## Test/evidence of suitability

`LICENSE` at root contains the SPDX canonical Apache-2.0 text (imported in the docs PR).

## Related PR/issues

- Resolves D-002. Dependency license posture cross-checked in ADR-0003.

# ADR-0006: Simulated-Clock Semantics — GET Returns Committed State

Status: **Accepted**  
Date: 2026-12-03  
Owners: glennprays

## Context and problem

D-005 asks how simulated time behaves. `docs/architecture/02-domain-and-data.md` ("Time semantics") fixes UTC instants and an injectable clock for tests, but left open whether a mock GET materializes transitions that are already due or returns the last committed state. Phase 2 (P2-01) introduces stateful simulation instances and scheduled transitions, so this must be settled before its schema and worker are designed.

## Decision

1. Production time comes from one injectable `java.time.Clock` bean in UTC. Once P2-01 lands, domain code never calls `now()` directly; it reads the bean.
2. A mock GET returns the last committed instance state. Reads never perform a transition.
3. A background worker commits transitions. A transition is due when `due_at <= clock.instant()`, so a transition scheduled for t = 10s is due at exactly t = 10s.
4. Tests drive a mutable fake `Clock` and use eventual assertions. No wall-clock sleeps at the transition boundary.

## Alternatives and trade-offs

- **Materialize on read**: a GET at the boundary would see the exact due state, but reads would write, race the worker for the same transition, and make "exactly one logical completion event" harder to guarantee, since both the read path and the worker could emit it.

## Consequences, risks and migration

- A GET at t >= 10s can still return PROCESSING until the worker commits the transition. The acceptance row "Complete, t >= 10s" is therefore tested as an eventual assertion, not an instantaneous one.
- The worker poll interval bounds the visible lag and becomes a P2-01 design input.
- No migration: no stateful simulation code exists yet.

## Test/evidence of suitability

None yet. This decision is unproven until P2-01 tests exercise the fake clock, the due boundary (`due_at <= clock.instant()`) and the eventual-state assertion.

## Related PR/issues

- Resolves D-005.

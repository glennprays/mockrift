# ADR-0002: AI Drafts, Deterministic Runtime and Durable State

Status: **Accepted** (verified Phase 0, see ADR-0003)

## Decision
LLM/AI only creates editable, validated versioned draft definitions; it is not consulted per inbound mock request. Published definitions immutable; domain state persisted per sandbox/run/entity; scheduled transitions and webhook outbox in PostgreSQL; callback delivery at-least-once.

## Why
Repeatability, latency, cost control, security and debuggability. Avoid relying on WireMock global scenario state for transaction-specific state. An actual execution trace must not be conflated with plan.

## Consequences
Requires schema/compiler, DB state model, idempotency, worker lease and recovery tests. LLM outputs can be invalid and require human approval. No marketing claim of exactly-once effect.

# ADR-0001: Modular Monolith and Single Application Image

Status: **Proposed baseline** (subject to compatibility/security verification)  
Context: Early open-source self-hosted tool with UI, control plane and mock runtime, single-team development, need easy installation and meaningful Java portfolio.

## Decision
Use Java/Spring Boot modular monolith with embedded WireMock and Spring AI; React/Vite static assets packaged into backend JAR; independent PostgreSQL service; distinct management and mock ingress ports. Domain state and durable job schedules remain PostgreSQL authoritative.

## Why
Single image reduces self-hosted setup and production Node runtime; Java-native WireMock extension points and Spring transactional orchestration provide real Java value; DB-first reliability without extra broker; code can later split at defined boundaries.

## Alternatives
- Multi-image React SPA + backend: valid, more deployment wiring, unnecessary initially.
- Next.js SSR: unnecessary for authenticated internal-style workspace.
- Separate mock service: worthwhile only for isolated tenant scaling or proven performance need.
- RabbitMQ/Redis: deferred until measured queue scale warrants it.

## Consequences
One JVM combines admin and traffic failure domains; separate listener and quotas are required. Need compatibility tests and concurrency/backpressure. Spring Boot static serving must not swallow API/mock routes. Future splitting should not change management contract.

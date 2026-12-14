# Contributing to Mockrift

Thanks for helping. This file covers local setup, the checks a pull request must pass, and how branches and commits
are named. For anything security-related, read [SECURITY.md](./SECURITY.md) first and do not open a public issue.

## Prerequisites

- JDK 25 (Temurin or any OpenJDK 25 build)
- Bun 1.4.2
- Docker with Compose v2 (server tests start PostgreSQL 18 with Testcontainers)
- Make

## Run it locally

The quickest way is the container stack:

```bash
cp .env.example .env    # set MOCKRIFT_DB_PASSWORD and MOCKRIFT_ADMIN_TOKEN (openssl rand -hex 32)
make up                 # compose.yaml + compose.build.yaml: builds this checkout, starts postgres + mockrift on 127.0.0.1:8080/8081
```

For day-to-day work, run the UI and the server separately so both reload quickly. You need a PostgreSQL on
`localhost:5432` (or `docker compose up -d postgres` with the port published).

```bash
# terminal 1: UI dev server on :5173, proxies /api to :8080
cd apps/web && bun install && bun run dev

# terminal 2: server on :8080, mock listener on :8081
cd apps/server && ./mvnw spring-boot:run
```

## Checks before you open a pull request

Unset `MOCKRIFT_*` and `DATABASE_URL` in your shell first; the server reads them in tests too.

```bash
make test-server   # ./mvnw -q verify, including Testcontainers PostgreSQL
make test-web      # API contract check, contrast check, lint, typecheck, vitest, production build
make site-test     # site generator tests, build and internal link check (when you touch site/ or tokens)
make golden        # optional: end-to-end flow on a throwaway Docker stack
```

CI runs the same `server`, `web`, `site` and `secrets` jobs on every pull request.

If you change `contracts/management-openapi.yaml`, run `cd apps/web && bun run gen:api` and commit the regenerated
`apps/web/src/lib/api-schema.ts`. `MockriftApplicationTests` fails when the contract and the implementation disagree.

## Branches and commits

- Branch from the latest `dev`: `feat/<issue>-topic`, `fix/<issue>-topic`, `docs/<issue>-topic`, and so on.
- Pull requests target `dev`. `main` only receives promotion pull requests from `dev`.
- Use [Conventional Commits](https://www.conventionalcommits.org/): `feat(scenarios): match effects by path pattern`.
  Scopes in use: `mocks`, `listener`, `scenarios`, `webhooks`, `agent`, `ai`, `web`, `db`, `infra`, `security`, `ci`,
  `site`, `docs`.
- Keep each commit buildable and about one thing. Several small commits are better than one large one.

The full workflow is in [docs/engineering/01-git-and-branching.md](./docs/engineering/01-git-and-branching.md) and the
quality bar in [docs/engineering/02-quality-and-coding.md](./docs/engineering/02-quality-and-coding.md).

## What a good pull request has

- A linked issue or a short description of the problem.
- Tests for the success path and at least one failure or edge case. Concurrency tests when the change touches claims,
  leases, idempotency or sessions.
- The exact commands you ran and their result.
- Screenshots in both themes for UI changes.
- An ADR in `docs/decisions/` if it changes architecture, a public contract, or adds a dependency.
- No credentials, real customer data or local machine paths anywhere, including fixtures and screenshots.

## Scope

Mockrift is a self-hosted team tool. Out of scope: hosted multi-tenancy, a workflow automation engine, a node-canvas
editor, GraphQL or gRPC mocking, enterprise SSO, calling an LLM while serving a mock, and claims of exactly-once
webhook delivery. Open an issue to discuss before working on anything large.

## License

By contributing you agree that your contributions are licensed under the [Apache License 2.0](./LICENSE).

SHELL := /bin/bash
COMPOSE := docker compose

.PHONY: up down logs ps test-server test-web golden

up:
	$(COMPOSE) up -d --build

down:
	$(COMPOSE) down

logs:
	$(COMPOSE) logs -f mockrift

ps:
	$(COMPOSE) ps

test-server:
	cd apps/server && ./mvnw -q verify

test-web:
	cd apps/web && bun run check:api && bun run check:contrast && bun run lint && bun run typecheck && bun run test && bun run build

golden:
	./scripts/golden.sh

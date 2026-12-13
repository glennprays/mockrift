SHELL := /bin/bash
COMPOSE := docker compose

.PHONY: up down logs ps test-server test-web golden agent-live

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

# Manual, not CI: the agent against a real OpenAI-compatible provider. Needs Docker and
# MOCKRIFT_AGENT_LIVE_BASE_URL, MOCKRIFT_AGENT_LIVE_API_KEY, MOCKRIFT_AGENT_LIVE_MODEL; skipped without them.
# Other MOCKRIFT_* and POSTGRES_PASSWORD variables are cleared so they cannot leak into the Spring test.
agent-live:
	@test -n "$$MOCKRIFT_AGENT_LIVE_BASE_URL" -a -n "$$MOCKRIFT_AGENT_LIVE_API_KEY" -a -n "$$MOCKRIFT_AGENT_LIVE_MODEL" \
		|| echo "agent-live: MOCKRIFT_AGENT_LIVE_* not all set; the test will be skipped"
	cd apps/server && env $$(env | grep -E '^(MOCKRIFT_|POSTGRES_PASSWORD)' | grep -v '^MOCKRIFT_AGENT_LIVE_' | cut -d= -f1 | sed 's/^/-u /') \
		./mvnw -q -Dtest=MockriftAgentLiveTests -Dsurefire.failIfNoSpecifiedTests=false test

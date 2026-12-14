SHELL := /bin/bash
COMPOSE := docker compose

.PHONY: up down logs ps test-server test-web golden agent-live site-build site-test site-serve

up:
	$(COMPOSE) -f compose.yaml -f compose.build.yaml up -d --build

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

# Website and docs (site/): build into _site/, test the generator, preview on http://localhost:4000
site-build:
	cd site && bun install --frozen-lockfile && bun run build

site-test:
	cd site && bun install --frozen-lockfile && bun test && bun run build

site-serve:
	cd site && bun install --frozen-lockfile && bun run serve

# Manual, not CI: the agent against a real OpenAI-compatible provider. Needs Docker and
# MOCKRIFT_AGENT_LIVE_BASE_URL, MOCKRIFT_AGENT_LIVE_API_KEY and MOCKRIFT_AGENT_LIVE_MODELS (comma-separated, first is
# primary; MOCKRIFT_AGENT_LIVE_MODEL also works); skipped without them. MOCKRIFT_AGENT_LIVE_ANTHROPIC_BASE_URL also runs
# the native Anthropic adapter. Results: apps/server/target/agent-live-report.md (no keys, no provider output).
# Other MOCKRIFT_* and DATABASE_URL variables are cleared so they cannot leak into the Spring test.
agent-live:
	@test -n "$$MOCKRIFT_AGENT_LIVE_BASE_URL" -a -n "$$MOCKRIFT_AGENT_LIVE_API_KEY" -a -n "$$MOCKRIFT_AGENT_LIVE_MODELS$$MOCKRIFT_AGENT_LIVE_MODEL" \
		|| echo "agent-live: MOCKRIFT_AGENT_LIVE_* not all set; the tests will be skipped"
	cd apps/server && env $$(env | grep -E '^(MOCKRIFT_|DATABASE_URL)' | grep -v '^MOCKRIFT_AGENT_LIVE_' | cut -d= -f1 | sed 's/^/-u /') \
		./mvnw -q -Dtest='MockriftAgentLive*Tests,AnthropicLiveTests' -Dsurefire.failIfNoSpecifiedTests=false test; \
		status=$$?; test -f target/agent-live-report.md && echo "report: apps/server/target/agent-live-report.md"; exit $$status

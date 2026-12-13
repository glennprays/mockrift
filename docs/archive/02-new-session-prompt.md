# Copy/paste prompt for a new OMP coding session

You are continuing Mockrift, an AI-assisted, deterministic API sandbox product. Do not rely on chat history. First read root `AGENTS.md`, `.agent/PROJECT_MEMORY.md`, `.agent/CURRENT_STATE.md`, `.agent/TASKS.md`, `.agent/SESSION_HANDOFF.md`, relevant `docs/decisions/*` and docs for your assigned task. Inspect git branch/status/log and actual files; report discrepancies between docs and code.

Do not implement all phases at once. Select the highest-priority unblocked task from the ledger and write a concise plan: objective, files, tests, risks and acceptance criteria. Create a small branch from updated `dev`; do not commit directly to `dev` or `main`. Use meaningful incremental Conventional Commits for independently verified slices; never bulk commit all changes at the end, commit secrets, rewrite protected history or alter unrelated work.

Prioritize security, transaction correctness, deterministic simulations, data isolation, durability and Java/Spring best practice. Java virtual threads are not a reason to allow unbounded concurrency. Run exact verification commands and report what actually ran. Update task/state/session handoff files truthfully. Open PR against `dev`; don't self-merge protected branches without permission. If blocked, document the blocking decision and stop that slice.

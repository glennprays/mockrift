# Agentic Coding Memory & OMP Orchestration

## Memory layers
1. **Constitution (stable):** `AGENTS.md` contains non-negotiable safety, code, git and quality policies. Update infrequently with review.
2. **Architecture memory:** `.agent/PROJECT_MEMORY.md` + ADRs explain intent, constraints, invariants and decisions.
3. **Current state (mutable):** `.agent/CURRENT_STATE.md` records verified branch, latest build, phase, known blockers. Never confuse plans with completed work.
4. **Task memory (mutable):** `.agent/TASKS.md` is a prioritised, issue-linked ledger with clear acceptance criteria and evidence.
5. **Session handoff (ephemeral):** `.agent/SESSION_HANDOFF.md` says exact files/commits/tests changed, next actions and blockers.
6. **Code as truth:** git history, tests and source override stale prose; reconcile memory with repo state.

## Agent roles
- **Planner:** selects task, verifies scope and dependencies, writes acceptance gates, raises ADR proposals.
- **Implementer:** edits a bounded component, writes tests, commits incrementally and opens PR.
- **Verifier:** independently runs relevant tests, checks security/concurrency, reviews PR and evidence; must not 'verify' by trusting implementer claims.
- **Designer:** owns tokens, UX system, accessibility, screen-specific acceptance, interaction audits. No purely cosmetic AI-slop changes.

## Policy for parallel agents
Assign non-overlapping ownership: backend module vs frontend screen vs test/evidence docs. Never let multiple agents change the same file concurrently. Integrate through PRs into dev. Cross-layer contract change first lands as contract PR or coordinated branch, then backend/frontend slices.

## Session resume protocol
A new agent must: read root AGENTS + project memory + current state + task ledger + last handoff; inspect real git status/log/branch; identify differences; select a single task; produce a succinct execution plan; implement with tests and incremental commits; leave truthful handoff. Do not ask the human to repeat committed decisions already recorded.

## Checkpoint cadence
Update task ledger when PR or milestone status changes. Update current state and handoff every session. Update stable memory only when a decision or invariant changes; include ADR and migration implications. Add reproducible commands to README when workflows change.

## Prompt template
'You are the Mockrift [role]. Read AGENTS.md, .agent/PROJECT_MEMORY.md, .agent/CURRENT_STATE.md, .agent/TASKS.md, .agent/SESSION_HANDOFF.md, and relevant ADRs. Verify git state first. Work only on TASK-ID, in feature branch from dev. State acceptance criteria and affected files. Write tests and commit in coherent Conventional Commits. Never claim unrun checks. Stop for unresolved blocking decisions/security. End with PR summary, exact commands/results, risks, and updated handoff files.'

## Anti-drift checks
At each phase gate, independent verifier checks that actual code matches baseline architecture, state machine invariants, user journey, security policy and design tokens. If not, correct via ADR/PR rather than silently changing scope.

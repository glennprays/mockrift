## Context
Closes #

## Change
<!-- What changes for a user or an operator, in one or two sentences. -->

## Verification
<!-- Exact commands and their results. Screenshots in both themes for UI changes. -->
- [ ] `make test-server`
- [ ] `make test-web`
- [ ] `make site-test` (if `site/` or design tokens changed)

## Migration and security notes
<!-- Database migrations, contract changes, new outbound calls, secrets handling. Write "none" if none. -->

## Checklist
- [ ] Branch from the latest `dev`; this PR targets `dev`
- [ ] Conventional Commits, one concern per commit
- [ ] Tests for success and failure paths (and concurrency where it applies)
- [ ] ADR added if architecture or a public contract changed
- [ ] No credentials, real user data or local paths

<!-- Maintainers: update .agent/CURRENT_STATE.md, TASKS.md and SESSION_HANDOFF.md when the change affects project state. -->

# Git Workflow — Mandatory (main / dev / Conventional Commits)

## Branch contract
- `main`: protected, release-ready and deployable. Tags `vMAJOR.MINOR.PATCH` come **only** from main. No direct commits or pushes.
- `dev`: protected integration branch for reviewed feature work. CI must pass. No direct feature commits; changes via PR.
- `feat/<issue>-short-topic`, `fix/<issue>-short-topic`, `refactor/<issue>-short-topic`, `docs/<issue>-short-topic`, `test/<issue>-short-topic`, `chore/<issue>-short-topic` created from fresh `dev`.
- `release/<version>` only when release stabilization truly needed; otherwise a tested `dev -> main` PR.
- `hotfix/<issue>-description` created from `main` for production urgent fixes, PR to `main`, then **back-merge/cherry-pick** to `dev` with a second reviewed PR. No long-lived divergence.

## Everyday cycle
```bash
git fetch origin
git switch dev
git pull --ff-only origin dev
git switch -c feat/123-scenario-patterns
# edit a coherent slice, run relevant tests
git add apps/server/src/main/java/... apps/server/src/test/java/...
git commit -m "feat(scenarios): match scenario effects by path pattern"
# next coherent slice & tests
git add contracts/management-openapi.yaml apps/server/src/...
git commit -m "test(scenarios): cover overlapping patterns and unknown names"
git push -u origin feat/123-scenario-patterns
# open pull request targeting dev, CI and review required
```
Never use `git add .` indiscriminately in a dirty workspace. Inspect `git diff --cached` before commit. Do not hide unrelated files in a commit.

## Conventional Commits
`<type>(<scope>)!: <imperative summary>` plus optional body and footers.
Types: `feat`, `fix`, `docs`, `test`, `refactor`, `perf`, `build`, `ci`, `chore`, `style`, `revert`.
Recommended scopes: `mocks`, `listener`, `scenarios`, `webhooks`, `agent`, `ai`, `web`, `db`, `infra`, `security`, `ci`, `site`, `docs`.
Good examples:
- `feat(listener): support request header matching`
- `test(webhooks): verify recovery after lease expiry`
- `fix(scenarios): isolate state by session`
- `refactor(web): extract traffic detail panel`
- `docs(architecture): record outbox consistency decision`
- `perf(listener): reduce matcher allocations`
Breaking example: `feat(api)!: rename mock revision field` with `BREAKING CHANGE: ...` footer.
No `update`, `fix stuff`, `wip`, `all changes`, or meaningless giant commits. Commit messages describe user-observable intent.

## Incremental commit guidance
- Target a coherent, reviewable unit after tests are green; often 1–5 files, but no arbitrary file-count limit.
- Typical feature PR has distinct commits for migration/domain, API/service, tests, UI, docs (when each builds sensibly). **Do not artificially split into broken intermediate commits**; keep each commit understandable and preferably buildable.
- No end-of-week bulk commits; no whole-phase mega PR. Prefer 1 issue -> 1 feature branch -> 1 PR, with acceptance criteria and review.
- If changes are coupled, single coherent commit is better than nonsensical micro-commits.
- Use interactive staging (`git add -p`) when useful; review diff and tests before committing.

## Promotion into main
1. Feature PRs target `dev`, pass CI, review and checklist; merge strategy squash or merge is team policy, but preserve meaningful commit semantics. Recommend **rebase/merge preserving well-structured incremental commits** in early solo project; don't squash everything by default.
2. Before release, create `dev -> main` release PR; run full E2E, integration, dependency/security, image build and migration checks.
3. Bump version/changelog, human approval, merge then annotated tag `v0.1.0` on main; publish image by SHA and semver.
4. Sync `dev` from main if release-only changes occurred. Never force push protected branches.

## GitHub protection / required checks
Both main and dev: PR required, no force pushes or deletion, required checks (backend test/build, frontend lint/typecheck/test/build, secret scan, contract checks), conversation resolution. main additionally release/security/E2E and at least one reviewer approval where practical; CODEOWNERS for critical modules. Use linear history if chosen consistently.

## Branch hygiene
Feature branch from latest dev; rebase on dev as needed **only if branch isn't shared**; use merge/update branch for shared branches. Delete feature branch after merge. PR description captures test evidence, risks and screenshots for UI work. Never commit `.env`, API keys or production fixtures.

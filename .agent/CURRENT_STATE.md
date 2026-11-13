# Current State — update every session

Last verified: planning-only kickoff pack. **No implemented application, CI evidence, builds or tests are claimed.**

## Branch/release
- Expected: `main` stable, `dev` integration. Actual branches not yet initialized/verified.
- Latest tagged release: none.
- Current phase: Phase 0 — repo bootstrapping and decision verification.

## Verified artifacts
- Planning docs, illustrative contracts and infrastructure templates.
- No runnable application scaffold verified.

## Next exact actions
1. Review blocker decisions and versions with actual dependency compatibility matrix.
2. Create repository + `main`/`dev`, add protections, upload documentation via incremental commits.
3. Scaffold Spring Boot health endpoint and React app, establish CI and dev Compose, then verify one-command launch.

## Known risks
- Embedded WireMock extension and framework compatibility uncertain until tested.
- Network-facing callbacks require SSRF policy and isolated local demonstration.
- Production service mode, repo name availability, domain, trademark not formally cleared.

# ADR-0020: Launch under the name Mockrift

Status: **Accepted**
Date: 2026-12-13
Owners: glennprays

## Context and problem

D-010 asked for a naming check before the repository goes public. "Mockrift" was a working name. Renaming after a
public release means changing the container image path, the documentation domain and the repository, so the decision
is cheap only before `v0.1.0`.

## What was checked (informal, not a legal clearance)

- GitHub: `bloveless/mockrift` is an unfinished Go project for API contract testing and mocking (created 2019, last
  commit 2026-05-31, one star), with a related `bloveless/mockrift-com` repository last pushed in 2023. Same name, same
  category.
- No `mockrift` package on npm or PyPI. `mockrift.com` did not resolve when checked.
- No trademark database (USPTO, EUIPO, WIPO) was searched.

## Decision

Launch as Mockrift, published as `glennprays/mockrift`, `ghcr.io/glennprays/mockrift` and
`mockrift.glennprays.com`. The owner accepts the overlap with the unfinished project above.

## Alternatives considered

- **Hold the launch** until a trademark search: safest, but delays a self-hosted, non-commercial open-source release.
- **Rename now**: avoids the overlap, but no alternative name was chosen and every brand asset would change.

## Consequences, risks and rollback

- If the other project's owner, or a trademark holder, objects, rename: new repository name (GitHub redirects the old
  one), new GHCR path (keep publishing the old path for one minor version), new subdomain with a redirect page. Record
  that in a new ADR.
- Closes D-010.

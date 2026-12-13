# ADR-0019: Label-driven releases, GHCR images and a Pages site

Status: **Accepted**
Date: 2026-12-13
Owners: glennprays

## Context and problem

Mockrift is about to be published. Until now CI only tested (`server`, `web`, `secrets`); there was no tag, image,
SBOM, vulnerability scan or public documentation site, and the release checklist deferred all of them. The sibling
projects (whatsapp-gateway, dbeasebackup) already release by pull-request label and host docs on GitHub Pages, so one
process across the three keeps maintenance small. The workflows need permissions CI never had (`contents: write`,
`packages: write`, `id-token: write`, `pages: write`), which is a security-relevant change.

## Decision

- **Release tag.** `release.yml` runs on every push to `main`. It reads the labels of the merged pull request for that
  commit. Exactly one of `release:major`, `release:minor`, `release:patch` bumps the highest `vX.Y.Z` tag (or
  `v0.0.0`), creates an annotated tag and a GitHub Release with generated notes. No label: no release. More than one:
  the run fails. A commit that already carries a `v*` tag, or a computed tag that already exists, is skipped. Only this
  job has `contents: write`.
- **Image.** `container.yml` runs after a successful release run on `main` (or by hand with a tag). It finds the tag on
  the released commit and does nothing if there is none, so ordinary promotions without a label publish nothing. It
  checks the tag is on `main`, builds `linux/amd64` and `linux/arm64` from `infra/docker/Dockerfile`, and pushes
  `ghcr.io/glennprays/mockrift:vX.Y.Z` and `:sha-<short>`. `:vX.Y` and `:latest` move only when the tag is the highest
  in its line, so republishing an old tag never rolls them back. OCI labels carry version, revision and license.
- **Supply chain.** Buildx provenance (`mode=max`) and SBOM attestations ride with the image; `attest-build-provenance`
  adds a GitHub artifact attestation; an SPDX SBOM from Syft is attached to the GitHub Release.
- **Vulnerability scan.** Trivy scans the pushed digest for fixable CRITICAL and HIGH findings and reports them (SARIF
  artifact, code-scanning upload where available, table in the log) without failing the job. The tag and image exist
  by then; failing would leave a release half-published while changing nothing about the image already pushed. Base
  images are digest-pinned and Dependabot proposes updates weekly, which is where fixes land.
- **Site.** `site/` holds a small Bun/TypeScript static generator (`marked` for Markdown, no framework). It reads
  colors and fonts from `apps/web/src/styles/tokens/tokens.json` and the self-hosted IBM Plex files, so the site and the
  app cannot drift. `pages.yml` builds and checks internal links on pull requests and deploys to GitHub Pages on `main`
  pushes that touch the site and after each release, at https://mockrift.glennprays.com. CI also runs the generator's
  tests and build as a `site` job.
- **Dependencies.** Dependabot opens weekly grouped updates against `dev` for Maven, both npm projects, the Dockerfile
  and GitHub Actions.
- **Pinned actions.** Every third-party action is pinned to a full commit SHA with its version as a comment, so a
  moved or compromised tag cannot change what runs with write permissions. Dependabot updates the SHA and the comment.

## Alternatives considered

- **Tag by hand.** Works, but is the step most often forgotten or mistyped; labels make the release decision part of
  the reviewed pull request.
- **release-please / semantic-release.** More automation (version files, changelog commits on `main`), but they write
  to protected branches and differ from the sibling projects.
- **Fail the release on Trivy findings.** Would need a scan before push (single-arch load build, then a second
  multi-arch build), doubling build time; a base-OS CVE without a fix would block every release. Can be revisited.
- **Docker Hub.** Needs separate credentials; GHCR uses `GITHUB_TOKEN` and links the package to the repository.
- **Docs framework (Astro, Docusaurus, VitePress) or Go like dbeasebackup.** Heavier toolchains for seven pages; Bun is
  already pinned in CI and the generator is a few hundred lines with tests.

## Consequences, risks and rollback

- Merging a `dev -> main` pull request with a release label publishes a public image. Review labels like code.
- `GITHUB_TOKEN` can push packages and tags in the two release jobs only; every other job keeps `contents: read`.
- GitHub Pages on a private repository needs a paid plan; the site deploys once the repository is public and the
  custom domain is set in Settings > Pages.
- Rollback: delete the workflow files. A bad release is fixed forward with a patch release; GHCR versions can be
  deleted from the package settings, and the GitHub Release and tag removed by hand.

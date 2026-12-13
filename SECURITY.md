# Security Policy

## Supported versions

| Version | Supported |
|---|---|
| 0.1.x | Yes |
| Older, unreleased builds | No |

## Reporting a vulnerability

Please report privately through GitHub:
[Report a vulnerability](https://github.com/glennprays/mockrift/security/advisories/new).
Do not open a public issue, pull request or discussion for a suspected vulnerability.

Include the version or commit, your configuration (with secrets removed), steps to reproduce, and what an attacker
gains. Expect an acknowledgement within 5 working days and a status update at least every 14 days until it is resolved.
Fixes ship in a patch release with a GitHub Security Advisory; you will be credited unless you ask not to be.

## Threat model in short

Mockrift is a self-hosted tool for one team. It is not designed to be a public, multi-tenant service. These are
intentional defaults; reports that bypass them are in scope:

- **Loopback first.** Compose publishes ports on `127.0.0.1`. A server bound beyond loopback refuses to start without an
  admin token or a team password.
- **Management access.** Team password (Argon2id), httpOnly session cookie with CSRF protection, hashed API tokens,
  optional admin token. Sign-in attempts are rate-limited.
- **Separate data plane.** The mock listener (8081) serves only `/s/{slug}/...`. WireMock's `/__admin` API answers 401.
  A mock can require an access key.
- **Outbound webhooks.** Default-deny host allowlist (`MOCKRIFT_CALLBACKS_ALLOWED_HOSTS`), no redirects, and a check of
  the address actually dialed.
- **Secrets at rest.** Provider keys and signing secrets are encrypted with a master key kept outside the database
  (ADR-0012). Access keys and API tokens are stored as hashes and shown once.
- **Agent.** No model is called while serving mocks. Runtime actions proposed by the agent wait for an explicit Allow.

Known limits, documented and not treated as vulnerabilities on their own: AI base-URL validation is resolve-then-connect
and leaves a DNS-rebinding window; chunked listener requests without a Content-Length are not pre-checked against the
size cap; webhook delivery is at-least-once.

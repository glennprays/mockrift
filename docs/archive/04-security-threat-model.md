# Security and Abuse Threat Model (MVP)

## Trust boundaries
Browser/UI <-> admin REST <-> DB; untrusted docs/prompts <-> LLM provider; external test client <-> mock listener; worker <-> arbitrary configured webhook receiver. Treat imported specs, responses, headers and AI drafts as untrusted data.

## Critical risks and required mitigations
| Risk | Mitigation and acceptance test |
|---|---|
| SSRF via webhook URL | Private/local-only default; allowlist destinations; parse URL, resolve DNS at connect time, reject loopback/link-local/metadata/private IP unless explicit local dev opt-in; validate each redirect or disable redirects; block DNS rebinding via connect-time address policy; no arbitrary scheme; limit ports. Default deny: `mockrift.callbacks.allowed-hosts` (ADR-0008). Tests cover 127.0.0.1, 169.254.169.254, IPv6, DNS changes, redirects. |
| Public management API | Bind locally by default; auth and network restrictions for remote; protect admin operations; no insecure public default. |
| Tenant/state leakage | Namespace sandbox/run/entity; always include authorization scope in lookups; test cross-run separation. |
| Secret leak | Encrypt provider API keys; redact headers/cookies/payload; never log prompt secrets or send them externally without consent. |
| Prompt injection in docs | Data is not instruction; typed schema validation; explicit user approval; never run arbitrary generated code. |
| Resource exhaustion | Max routes per sandbox, payload size, delay, concurrent requests, scheduled jobs, outbound connections, log retention; timeouts and backpressure. |
| Mock route takeover | Separate ports and explicit route prefixes, no wildcard catching `/api` or dashboard paths. |
| Script/template injection | Safe whitelisted response interpolation, no unrestricted expressions or shell execution. |
| Webhook replay | HMAC with timestamp, signed body, event ID dedup guidance, secret rotation support. |
| Supply chain | Pin dependencies, lockfile, Dependabot/Renovate, vulnerability scan, non-root container. |
| Persistence/data loss | Migration dry-run, backups, transaction consistency, retention policy, recovery tests. |

## HTTP and browser hardening
Explicit CORS origins, CSRF policy consistent with chosen auth, secure cookies if sessions, CSP for UI, consistent JSON content types; never use wildcard CORS with credentials. Serve static assets safely with SPA fallback restricted to UI routes.

## Threat-model test matrix
Untrusted callback -> reject; malformed spec -> validation failure; massive payload -> bounded 413; large delay -> cap or error; callback 302 to private IP -> blocked; same Idempotency-Key raced -> one logical transfer; webhook attempt crash -> may redeliver, stable logical event; sample secrets -> masked in inspector.

## Accepted residual risks (0.1.0)
- AI chat uses Spring AI's OpenAI OkHttp client; its redirect policy is not controlled by this application. `listModels` and callback delivery disable redirects.
- AI base-URL validation is resolve-then-connect, so a DNS-rebinding window exists. Callback delivery has a connect-time address guard (`CallbackClient.Guard`).
- Management auth is a single static bearer token (ADR-0005 amendment); no per-user identity or audit trail.

## Public deployment gate
Do not make mock runtime internet-accessible until routing limits, sandbox auth/key policy, abuse limits and egress controls are reviewed. Multi-tenant hosted mode requires a new threat model and isolation architecture; current MVP is private/self-hosted.

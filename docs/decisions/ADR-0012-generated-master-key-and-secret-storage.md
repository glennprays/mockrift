# ADR-0012: Generated Master Key and Encrypted Signing Secrets

Status: **Accepted**  
Date: 2026-12-05  
Owners: glennprays

## Context and problem

ADR-0010 required `MOCKRIFT_SECRET_KEY` by hand or the AI settings stayed disabled, and ADR-0008 stored callback signing secrets in plaintext and silently sent nothing without one. Both are setup friction on the main path and a plaintext secret at rest.

## Decision

- **Master key resolution** (`MasterKeyStore`): `MOCKRIFT_SECRET_KEY` (base64, 32 bytes) wins. Otherwise `<data-dir>/secret.key` is used; the data directory is `MOCKRIFT_DATA_DIR` (`/data`, a named volume in Compose). When neither exists a key is generated: written to an owner-only (0600) temp file and hard-linked into place, which is atomic and never overwrites. A concurrent first boot adopts the winner's key.
- **Never regenerate.** If ciphertext exists in the database and no key is found, startup fails ("refusing to generate a new key"). A corrupt key file or a bad environment key fails startup and is not touched.
- **Fail closed on a wrong key.** `SecurityBootstrap` decrypts every stored AI key and signing secret at startup; any failure aborts startup and nothing is rewritten.
- **Purpose-bound ciphertext.** `SecretCipher` writes `v2:` with associated data `purpose[:context]` (AI provider key; signing secret bound to its mock id). `v1:` AI ciphertext from P3-01 (fixed associated data) stays readable and is re-encrypted as `v2:` the next time the key is saved.
- **Signing secrets.** A mock gets a 32-byte random secret (`whsec_` + base64url) at creation, returned once in the create response and stored encrypted. `POST /sandboxes/{id}/signing-secret/rotate` returns a new one once. The legacy `PUT .../callback-signing-secret` stays for existing clients. Deliveries sign with the current secret at send time. Existing plaintext rows are encrypted in place at startup in one transaction with their value unchanged (`secret` is nulled, `secret_enc` set, a CHECK enforces exactly one form), so receivers verifying with the old secret keep working. Restarts are idempotent.
- AI settings no longer depend on a hand-set key: `encryptionAvailable` is always true and `SECRET_KEY_MISSING` is gone.

## Alternatives considered

- Keep a required env key: contradicts the setup goal.
- Store the key in the database: defeats encryption at rest.
- Derive per-mock keys: unnecessary; associated data already prevents cross-use.

## Consequences and rollback

The key file must be backed up with the database; losing it makes stored secrets unreadable (startup refuses, data is preserved). V8 is additive apart from relaxing `sandbox_secrets.secret` to nullable; rolling back the application after the in-place encryption would need the old code to read `secret_enc`, so restore the pre-upgrade database backup to roll back. Bouncy Castle 1.84 is pinned in the pom (not managed by Spring Boot) for Argon2.

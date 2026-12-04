# ADR-0013: Runtime Fault Overlay and Safe Publish

Status: **Accepted**  
Date: 2026-12-04  
Owners: glennprays

## Context and problem

Revision faults (ADR-0009) are part of the definition: changing one means a publish, and a publish ended the run and cleared every item. Teams need to turn a fault on while their app runs, and to publish a small change without losing the items they are watching.

## Decision

- **Overlay, not revision.** Fault switches live in `fault_switches` (V9), independent of revisions and runs. Switching on or off writes one row and takes effect within the 500 ms cache TTL; it never publishes and never resets state. A new switch starts off.
- **Rules.** `every_nth`, `percent`, `next_n`. Counters are per run and switch (`fault_switch_counters`: served, fired) and advance atomically; `percent` draws from `SplittableRandom(seed, switch, n)`, so the same seed and order give the same picks. A reset starts a clean count.
- **Precedence.** When several switches fire on one call the most disruptive wins (reset, timeout, status, delay), ties to the earliest created. A runtime fault overrides the revision profile for that call and the request log records `source: runtime`.
- **Auto-off.** An optional window (1 minute to 7 days) after which the switch counts as off without a write.
- **Webhook faults.** `duplicate` raises the delivery job's duplicate count; `suppress_delivery` ends the job `DEAD` with `SUPPRESSED_BY_FAULT` before anything is sent. `webhook_before_response` commits the create call's first transition (no delay, emits a webhook) before the response, so the event and delivery job exist durably first. This is a durable enqueue, not guaranteed network delivery; delivery remains at-least-once and asynchronous. Enabling it where it cannot apply is refused with `FAULT_NOT_APPLICABLE` and the reason.
- **Presets.** `flaky_provider`, `full_outage`, `slow_day` replace any earlier copy and switch their rules on; `all_off` switches every fault on the mock off. The UI shows the exact rules before applying.
- **Safe publish.** `PublishClassifier` compares the draft with the live revision. A change to states, initial state, or a transition's from, to, timing or emitted event is **state**: it ends the run. Everything else (responses, match rules, endpoints, idempotency, webhook url and retry) is **hot**: the active run is rebound to the new revision, keeping items, counters, seed, pending transitions and jobs. `GET .../publish-preview` returns the classification, the changes, the number of items at risk and a checksum. A state publish with items present is refused with `PUBLISH_NEEDS_CONFIRMATION` unless `confirmChecksum` matches, so a stale confirmation cannot clear items for a draft that changed.
- **Audit.** Every switch, preset and publish (with classification and items cleared) is recorded in the activity log with the actor.

## Alternatives considered

- Runtime faults as a published revision field: forces a publish per toggle. Rejected.
- Always preserving state on publish: leaves instances in states the new revision does not define.
- Classifying by diffing text: noisy; the structural comparison names what changed.
- Confirmation without a checksum: a draft edited after the preview could clear items unseen.

## Consequences

Migration V9. Contract 0.11.0 adds fault endpoints, `publish-preview` and the optional publish body. Single-node assumption as in ADR-0009: multi-node cache invalidation arrives with leasing.

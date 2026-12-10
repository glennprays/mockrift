# Golden example: payment provider (synthetic)

Start a new mock from the **Payment transfer** template (first screen, or `POST /api/v1/mocks/from-template` with
`{"templateId":"payment-transfer"}`). It saves one resource, four endpoints and two scenarios as one revision:

| Part | What it does |
|---|---|
| Resource `transfers` | Records start `PROCESSING`; after 10 s a record becomes `SUCCESS` and sends `transfer.completed`. A `DELETE /transfers/{id}` call moves it to `CANCELLED` and sends `transfer.cancelled`. |
| `POST /transfers` | Creates a record and answers 201 after 120 ms. A body amount of 99999999 gets the 402 response. `Idempotency-Key` is optional: the same key and body replays the first answer. |
| `GET /transfers/{id}`, `GET /transfers` | Read one record or the list in the caller's session. |
| Scenario `insufficient-balance` | Send `Mockrift-Scenario: insufficient-balance` and the create call answers 402; a call without it still gets 201. |
| Scenario `provider-timeout` | Every third create call holds the response for 30 s. |

Data is isolated per `Mockrift-Session` header (no header means the shared session); reset one session without touching the others.

Webhooks go to the mock's receivers (Mock overview, Webhooks). Before Mockrift calls a host, the operator lists it in
`MOCKRIFT_CALLBACKS_ALLOWED_HOSTS` (default: deny all). Verify `Mockrift-Signature` = `v1=` + hex HMAC-SHA256(signing
secret, `Mockrift-Timestamp` + "." + body) and deduplicate on `Mockrift-Event-Id`: delivery is at-least-once, so a retry
carries the same event id and a new `Mockrift-Attempt-Id`.

## Run it

`make golden` builds the image, starts an isolated stack (project `mockrift-golden`, ports 18080/18081/19000, its own
volume) and walks this example through a scenario call next to a plain call, idempotent replay, a signed webhook, a
restart while a change is due, the CI API and a session reset. `MockriftResourcesTests`, `MockriftScenarioTests` and
`MockriftWebhooksV2Tests` cover the same behavior in-process.

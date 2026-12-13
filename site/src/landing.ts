import { esc, highlight } from "./html";
import { REPO, copyBlock, type Ctx } from "./layout";

const sh = (code: string) => highlight(code, "bash");

/** A traffic row in the hero strip and the ledger use the same columns. */
const trafficRow = (time: string, session: string, kind: string, kindClass: string, what: string, result: string, resultClass: string) =>
  `<li><span class="t-time">${time}</span><span class="t-session">${session}</span><span class="${kindClass}">${kind}</span><span class="t-what">${what}</span><span class="${resultClass}">${result}</span></li>`;

function workbench(): string {
  return `<figure class="wb" data-wb aria-labelledby="wb-caption">
  <figcaption id="wb-caption" class="wb-caption"><span class="dot" aria-hidden="true"></span>Simulated preview · Payment transfer template</figcaption>
  <div class="wb-window">
    <div class="wb-top"><span class="wb-brand">mock<i aria-hidden="true"></i>rift</span><span class="muted">Payments</span><span class="wb-live">Live, rev 3</span></div>
    <div class="wb-tabs" role="tablist" aria-label="Preview views">
      <button type="button" role="tab" id="wbt-send" aria-controls="wbp-send" aria-selected="true">Endpoint &amp; Send</button>
      <button type="button" role="tab" id="wbt-state" aria-controls="wbp-state" aria-selected="false" tabindex="-1">State &amp; Webhook</button>
      <button type="button" role="tab" id="wbt-scenario" aria-controls="wbp-scenario" aria-selected="false" tabindex="-1">Scenario: 402</button>
      <button type="button" role="tab" id="wbt-agent" aria-controls="wbp-agent" aria-selected="false" tabindex="-1">Agent Approval</button>
    </div>

    <div class="wb-panel" role="tabpanel" id="wbp-send" aria-labelledby="wbt-send" tabindex="0">
      <div class="wb-url"><span class="m-post">POST</span><span class="mono"><span class="muted">/s/payments</span>/transfers</span><button type="button" class="wb-send js-only" data-wb-send>Send</button></div>
      <div class="wb-headers mono">
        <div><span class="muted">Mockrift-Session</span> ci-pr-48</div>
        <div class="wb-scenario-row"><span class="muted">Mockrift-Scenario</span>
          <span class="seg js-only" role="radiogroup" aria-label="Mockrift-Scenario header">
            <button type="button" role="radio" aria-checked="true" data-wb-scenario="">none</button>
            <button type="button" role="radio" aria-checked="false" data-wb-scenario="insufficient-balance">insufficient-balance</button>
          </span>
          <noscript><span>none</span></noscript>
        </div>
      </div>
      <div class="wb-result" data-wb-result aria-live="polite">
        <div class="wb-status"><span class="s-ok" data-wb-code>201</span><span class="muted" data-wb-took>144 ms</span></div>
<pre class="mono" data-wb-body>{
  "transferId": "rec_c9f44fef9861",
  "status": "PROCESSING",
  "amount": "150000"
}</pre>
      </div>
    </div>

    <div class="wb-panel" role="tabpanel" id="wbp-state" aria-labelledby="wbt-state" tabindex="0" hidden>
      <div class="wb-record mono"><span class="muted">transfers /</span> rec_c9f44fef9861 <span class="muted">· session ci-pr-48</span></div>
      <ol class="wb-states" data-wb-states>
        <li class="done"><span class="st">PROCESSING</span><span class="muted">created by POST /transfers</span></li>
        <li class="done"><span class="st">after 10 s</span><span class="bar" aria-hidden="true"><span data-wb-progress></span></span><span class="muted" data-wb-timer>simulated, compressed to 1.8 s</span></li>
        <li class="done" data-wb-final><span class="st s-ok">SUCCESS</span><span class="muted">emits transfer.completed</span></li>
      </ol>
      <div class="wb-hook mono" data-wb-hook>
        <div><span class="m-post">POST</span> http://receiver:9000/hook <span class="s-ok">200 OK</span> <span class="muted">· attempt 1</span></div>
        <div><span class="muted">Mockrift-Event-Id</span> evt_5b0f0c2e9a3d</div>
        <div><span class="muted">Mockrift-Signature</span> v1=6a8f… <span class="muted">(HMAC-SHA256)</span></div>
      </div>
      <button type="button" class="wb-replay js-only" data-wb-replay>Replay</button>
    </div>

    <div class="wb-panel" role="tabpanel" id="wbp-scenario" aria-labelledby="wbt-scenario" tabindex="0" hidden>
      <p class="wb-note">Two CI jobs call the same endpoint at the same moment. Only one asked for the failure.</p>
      <div class="wb-split">
        <div class="wb-lane">
          <div class="mono"><span class="muted">Mockrift-Session</span> ci-pr-48</div>
          <div class="mono"><span class="muted">Mockrift-Scenario</span> insufficient-balance</div>
          <div class="wb-lane-result"><span class="s-err">402</span> <span class="mono">insufficient_balance</span></div>
        </div>
        <div class="wb-lane">
          <div class="mono"><span class="muted">Mockrift-Session</span> ci-pr-49</div>
          <div class="mono"><span class="muted">Mockrift-Scenario</span> <span class="faint">(none)</span></div>
          <div class="wb-lane-result"><span class="s-ok">201</span> <span class="mono">PROCESSING</span></div>
        </div>
      </div>
      <button type="button" class="wb-replay js-only" data-wb-both>Send both</button>
    </div>

    <div class="wb-panel" role="tabpanel" id="wbp-agent" aria-labelledby="wbt-agent" tabindex="0" hidden>
      <div class="wb-chat"><span class="muted">You</span> clean up the data from ci-pr-48 so I can rerun it</div>
      <div class="wb-card" data-wb-card>
        <div class="wb-card-title">Reset the data of the session <span class="mono">ci-pr-48</span></div>
        <div class="muted mono">reset_session · removes records, pending state changes and idempotency keys</div>
        <div class="wb-card-actions js-only" data-wb-actions>
          <button type="button" class="btn btn-primary btn-sm" data-wb-allow>Allow</button>
          <button type="button" class="btn btn-sm" data-wb-deny>Deny</button>
        </div>
        <p class="wb-card-out" data-wb-outcome aria-live="polite"><noscript>Waiting for Allow or Deny. Nothing runs before a click.</noscript></p>
      </div>
      <button type="button" class="wb-replay js-only" data-wb-again hidden>Ask again</button>
    </div>

    <div class="wb-traffic">
      <div class="wb-traffic-head"><span>Traffic</span><span class="muted">this mock, live</span></div>
      <ol class="t-rows mono" data-wb-traffic aria-live="off">
        ${trafficRow("09:14:07", "ci-pr-48", "POST", "m-post", "/transfers", "201", "s-ok")}
        ${trafficRow("09:14:07", "ci-pr-49", "POST", "m-post", "/transfers <span class=\"amber\">insufficient-balance</span>", "402", "s-err")}
        ${trafficRow("09:14:17", "ci-pr-48", "STATE", "m-get", "PROCESSING → SUCCESS", "done", "muted")}
        ${trafficRow("09:14:17", "ci-pr-48", "HOOK", "m-get", "transfer.completed → receiver", "200", "s-ok")}
      </ol>
    </div>
  </div>
</figure>`;
}

const ledger = [
  ["09:14:07.212", "ci-pr-48", "POST", "m-post", "/s/payments/transfers", "201 PROCESSING", "s-ok"],
  ["09:14:07.391", "ci-pr-49", "POST", "m-post", "/s/payments/transfers · scenario insufficient-balance", "402", "s-err"],
  ["09:14:07.402", "ci-pr-49", "POST", "m-post", "/s/payments/transfers", "201 PROCESSING", "s-ok"],
  ["09:14:17.236", "ci-pr-48", "STATE", "m-get", "rec_c9f4 PROCESSING → SUCCESS · after 10 s", "done", "muted"],
  ["09:14:17.251", "ci-pr-48", "HOOK", "m-get", "transfer.completed · evt_5b0f · attempt 1", "503 · retry", "s-err"],
  ["09:14:18.744", "ci-pr-48", "HOOK", "m-get", "transfer.completed · evt_5b0f · attempt 2", "200 ok", "s-ok"],
  ["09:14:19.010", "ci-pr-48", "GET", "m-get", "/s/payments/transfers/rec_c9f4", "200 SUCCESS", "s-ok"],
];

const capabilities: { title: string; body: string; code: string; lang: string; href: string }[] = [
  {
    title: "Stateful resources and templates",
    body: "Endpoints create, read, update and delete records in the caller's session. Responses render record fields, the request, or the whole list.",
    code: `{ "transferId": "{{record.id}}",\n  "status": "{{record.state}}",\n  "amount": "{{request.body.amount}}" }`,
    lang: "json",
    href: "docs/mocks-and-state/",
  },
  {
    title: "Header and team scenarios",
    body: "Ask for a failure in one call, or switch it on for everyone for an hour. Patterns like every 3rd call are counted per session, so runs repeat.",
    code: `Mockrift-Scenario: insufficient-balance\n# → 402 for this call only`,
    lang: "bash",
    href: "docs/scenarios-and-sessions/",
  },
  {
    title: "Durable signed webhooks",
    body: "Events live in PostgreSQL, are signed with HMAC-SHA256, and retry with backoff. Same event id on every attempt.",
    code: `Mockrift-Event-Id: evt_5b0f0c2e9a3d\nMockrift-Signature: v1=hex(hmac(ts + "." + body))`,
    lang: "bash",
    href: "docs/webhooks/",
  },
  {
    title: "CI API, import and export",
    body: "Reset a session, assert records and calls, wait for a webhook. Bring in OpenAPI 3 or Postman v2.1; export both.",
    code: `POST /api/v1/mocks/by-slug/payments/sessions/ci-48/reset\nGET  .../sessions/ci-48/deliveries/wait?event=transfer.completed`,
    lang: "bash",
    href: "docs/ci-and-import/",
  },
  {
    title: "Approval-gated agent",
    body: "Optional. Proposals open as unsaved tabs. Runtime actions show a card and run only after Allow. Resetting shared data always asks.",
    code: `reset_session { "session": "ci-pr-48" }\n→ waiting for Allow or Deny`,
    lang: "bash",
    href: "docs/agent-and-security/",
  },
  {
    title: "Security defaults",
    body: "Loopback ports, refuse-to-start without a password or token off loopback, default-deny webhook hosts, /__admin blocked, encrypted secrets.",
    code: `MOCKRIFT_CALLBACKS_ALLOWED_HOSTS=   # empty: deliver nowhere\nGET :8081/__admin/mappings          # 401`,
    lang: "bash",
    href: "docs/agent-and-security/",
  },
];

export function landingBody(ctx: Ctx): string {
  const r = ctx.root;
  const ci = `SLUG=payments; S="ci-$GITHUB_RUN_ID"; H="Authorization: Bearer $MOCKRIFT_TOKEN"
API=http://localhost:8080/api/v1/mocks/by-slug/$SLUG/sessions/$S

# 1. start clean
curl -sf -X POST -H "$H" $API/reset

# 2. your tests call the mock and send Mockrift-Session: $S
PAYMENTS_URL=http://localhost:8081/s/payments MOCK_SESSION=$S npm test

# 3. wait for the webhook, then assert what was stored
curl -sf -H "$H" "$API/deliveries/wait?event=transfer.completed&timeout=30s"
curl -sf -H "$H" "$API/records?resource=transfers" | jq '.items | length'`;

  return `<section class="hero"><div class="wrap hero-grid">
  <div class="hero-copy">
    <h1>Mock APIs that behave like production.<span>State, scenarios, and signed webhooks, without a flaky sandbox.</span></h1>
    <p class="lede">Mockrift is a self-hosted workbench for the third-party APIs your backend calls. Write what the provider answers and press Save: records change state over time, webhooks go out signed, and each test asks for its own failure by header.</p>
    ${copyBlock(sh("docker compose up -d"), "Start")}
    <div class="cta"><a class="btn btn-primary" href="${r}docs/quick-start/">Quick start</a><a class="btn" href="${r}docs/">Browse docs</a></div>
  </div>
  ${workbench()}
</div></section>

<section class="proof" aria-label="What holds"><div class="wrap proof-grid">
  <div><h2>Save is live</h2><p>Each save compiles a full snapshot in one transaction. A broken save changes nothing.</p></div>
  <div><h2>Per-session isolation</h2><p><code>Mockrift-Session</code> keeps every test's records, keys and pending changes apart.</p></div>
  <div><h2>Signed webhooks</h2><p>HMAC-SHA256, stable event ids, retries. At least once, by design.</p></div>
  <div><h2>Approval-gated AI</h2><p>Optional, never in the serving path. Runtime actions wait for your Allow.</p></div>
</div></section>

<section class="sec" id="ledger" aria-labelledby="ledger-title"><div class="wrap">
  <header class="sec-head"><span class="sec-num">01 / CALL LEDGER</span><h2 id="ledger-title">One feed of calls, state changes and deliveries</h2><span class="sec-tag">Example data</span></header>
  <div class="table-wrap ledger"><table>
    <thead><tr><th scope="col">Time</th><th scope="col">Session</th><th scope="col">Kind</th><th scope="col">What happened</th><th scope="col">Result</th></tr></thead>
    <tbody>${ledger.map(([t, s, k, kc, w, res, rc]) => `<tr><td>${t}</td><td>${s}</td><td class="${kc}">${k}</td><td>${esc(w)}</td><td class="${rc}">${res}</td></tr>`).join("")}</tbody>
  </table></div>
  <p class="foot">The receiver answered 503 on the first attempt, so the worker retried with backoff and the same <code>Mockrift-Event-Id</code>. The 402 went only to <code>ci-pr-49</code>, which sent <code>Mockrift-Scenario</code>; its next call and every <code>ci-pr-48</code> call were unaffected.</p>
</div></section>

<section class="sec" id="how" aria-labelledby="how-title"><div class="wrap how-grid">
  <header class="sec-head"><span class="sec-num">02 / HOW IT WORKS</span><h2 id="how-title">Two ports, one database, nothing on the request path you did not write</h2></header>
  ${architecture()}
  <ol class="steps">
    <li><strong>You save.</strong> The control plane on <code>:8080</code> validates the item and stores a revision with a compiled snapshot.</li>
    <li><strong>Your app calls.</strong> The listener on <code>:8081</code> serves only <code>/s/{slug}/...</code> from that snapshot and the session's records.</li>
    <li><strong>State moves.</strong> Due changes are stored in PostgreSQL, so they happen on time even across a restart.</li>
    <li><strong>Webhooks go out.</strong> The worker signs and delivers each event to allowlisted hosts, and retries until it gets a 2xx.</li>
  </ol>
</div></section>

<section class="sec" id="capabilities" aria-labelledby="cap-title"><div class="wrap">
  <header class="sec-head"><span class="sec-num">03 / CAPABILITIES</span><h2 id="cap-title">What a mock can do</h2></header>
  <div class="cap-grid">
    ${capabilities.map((c) => `<article class="cap"><h3>${esc(c.title)}</h3><p>${esc(c.body)}</p><pre class="mono"><code>${highlight(c.code, c.lang)}</code></pre><a href="${r}${c.href}">Read the guide</a></article>`).join("\n    ")}
  </div>
</div></section>

<section class="sec" id="ci" aria-labelledby="ci-title"><div class="wrap ci-grid">
  <header class="sec-head"><span class="sec-num">04 / CI WORKFLOW</span><h2 id="ci-title">A test pipeline, start to finish</h2></header>
  <div class="ci-code">${copyBlock(sh(ci), "bash")}</div>
  <ol class="steps">
    <li><strong>Name a session per run.</strong> Parallel jobs never see each other's records.</li>
    <li><strong>Reset it.</strong> Records, pending state changes and idempotency keys of that session go; nothing else does.</li>
    <li><strong>Run your tests</strong> against <code>http://localhost:8081/s/payments</code>. Your client sends the session header on every call, and <code>Mockrift-Scenario</code> only in the test that needs the failure.</li>
    <li><strong>Wait and assert.</strong> Block until the webhook your app reacts to was delivered, then check what was stored.</li>
  </ol>
</div></section>

<section class="sec" id="limits" aria-labelledby="limits-title"><div class="wrap">
  <header class="sec-head"><span class="sec-num">05 / HONEST LIMITS</span><h2 id="limits-title">What Mockrift does not do</h2></header>
  <ul class="limits">
    <li><strong>Not a hosted service.</strong> One team, your machine or private network. No multi-tenancy.</li>
    <li><strong>At least once, not exactly once.</strong> Receivers deduplicate on <code>Mockrift-Event-Id</code>.</li>
    <li><strong>No model while serving.</strong> Answers come from saved snapshots and stored records only.</li>
    <li><strong>Loopback first.</strong> Exposing it wider needs your own proxy, TLS and access rules.</li>
  </ul>
</div></section>

<section class="sec" id="start" aria-labelledby="start-title"><div class="wrap">
  <header class="sec-head"><span class="sec-num">06 / START IN TWO MINUTES</span><h2 id="start-title">Run it locally</h2></header>
  <ol class="start">
    <li><span class="n">1</span><div><h3>Get the compose file</h3>${copyBlock(sh("git clone https://github.com/glennprays/mockrift.git && cd mockrift"), "bash")}</div></li>
    <li><span class="n">2</span><div><h3>Set two secrets</h3>${copyBlock(sh(`cp .env.example .env\n# POSTGRES_PASSWORD=$(openssl rand -hex 24)\n# MOCKRIFT_ADMIN_TOKEN=$(openssl rand -hex 32)`), "bash")}</div></li>
    <li><span class="n">3</span><div><h3>Start and open :8080</h3>${copyBlock(sh("docker compose up -d\ncurl -s http://localhost:8080/api/v1/health"), "bash")}<p class="muted">To skip the build, point the <code>mockrift</code> service at <code>ghcr.io/glennprays/mockrift:latest</code>.</p></div></li>
  </ol>
  <div class="cta"><a class="btn btn-primary" href="${r}docs/quick-start/">Full quick start</a><a class="btn" href="${REPO}">View on GitHub</a></div>
</div></section>`;
}

function architecture(): string {
  return `<figure class="arch">
<svg viewBox="0 0 640 286" role="img" aria-labelledby="arch-title arch-desc">
  <title id="arch-title">Mockrift architecture</title>
  <desc id="arch-desc">A browser or CI talks to the control plane on port 8080. Your app calls the mock listener on port 8081. Both use PostgreSQL. A webhook worker reads the outbox and calls allowlisted receivers. The control plane can call an optional model provider.</desc>
  <defs><marker id="ah" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="7" markerHeight="7" orient="auto"><path d="M0 0L8 4L0 8z" class="a-fill"/></marker></defs>
  <g class="a-box"><rect x="8" y="30" width="132" height="52" rx="3"/><text x="74" y="54">Browser or CI</text><text x="74" y="70" class="a-sub">UI, /api/v1</text></g>
  <g class="a-box"><rect x="8" y="140" width="132" height="52" rx="3"/><text x="74" y="164">Your app</text><text x="74" y="180" class="a-sub">under test</text></g>
  <g class="a-box a-key"><rect x="196" y="30" width="168" height="52" rx="3"/><text x="280" y="54">Control plane :8080</text><text x="280" y="70" class="a-sub">auth, revisions, agent</text></g>
  <g class="a-box a-key"><rect x="196" y="140" width="168" height="52" rx="3"/><text x="280" y="164">Listener :8081</text><text x="280" y="180" class="a-sub">/s/{slug} only</text></g>
  <g class="a-box"><rect x="420" y="84" width="212" height="56" rx="3"/><text x="526" y="108">PostgreSQL</text><text x="526" y="124" class="a-sub">snapshots, records, outbox</text></g>
  <g class="a-box"><rect x="420" y="200" width="212" height="52" rx="3"/><text x="526" y="224">Webhook worker</text><text x="526" y="240" class="a-sub">signed, retried, allowlisted</text></g>
  <g class="a-box a-dim"><rect x="420" y="8" width="212" height="44" rx="3"/><text x="526" y="34" class="a-sub">Model provider (optional)</text></g>
  <path d="M140 56H190" class="a-line" marker-end="url(#ah)"/>
  <path d="M140 166H190" class="a-line" marker-end="url(#ah)"/>
  <path d="M364 56H392V104H414" class="a-line" marker-end="url(#ah)"/>
  <path d="M364 166H392V120H414" class="a-line" marker-end="url(#ah)"/>
  <path d="M526 140V194" class="a-line" marker-end="url(#ah)"/>
  <path d="M364 44H392V30H414" class="a-line a-dash" marker-end="url(#ah)"/>
  <g class="a-box"><rect x="8" y="226" width="132" height="52" rx="3"/><text x="74" y="250">Your receiver</text><text x="74" y="266" class="a-sub">verifies, dedupes</text></g>
  <path d="M420 238H392V252H146" class="a-line a-accent" marker-end="url(#ah)"/>
</svg>
</figure>`;
}

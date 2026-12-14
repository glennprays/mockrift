import { esc, highlight } from "./html";
import { REPO, copyBlock, type Ctx } from "./layout";

const json = (code: string) => `<pre class="json"><code>${highlight(code, "json")}</code></pre>`;

const icon = (paths: string) =>
  `<svg class="pillar-icon" viewBox="0 0 20 20" width="20" height="20" aria-hidden="true" focusable="false" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round">${paths}</svg>`;

type Tab = { id: string; title: string; sub: string };

function tabs(group: string, label: string, items: Tab[], cls: string): string {
  return `<div class="${cls}" role="tablist" aria-label="${esc(label)}">${items
    .map(
      (t, i) =>
        `<button type="button" role="tab" id="${group}-t-${t.id}" aria-controls="${group}-p-${t.id}" aria-selected="${i === 0}"${i ? ' tabindex="-1"' : ""}><span class="tab-title">${esc(t.title)}</span>${t.sub ? `<span class="tab-sub">${esc(t.sub)}</span>` : ""}</button>`,
    )
    .join("")}</div>`;
}

function stage(): string {
  const views: Tab[] = [
    { id: "agent", title: "AI Agent", sub: "Draft mocks and approve actions" },
    { id: "state", title: "Stateful Mocks", sub: "Records change state and emit webhooks" },
    { id: "scenarios", title: "Scenarios", sub: "Force failures for one call or one team" },
  ];
  return `<div class="stage" data-stage>
  ${tabs("stage", "Product views", views, "stage-tabs")}
  <div class="stage-frame">
    <div class="stage-chrome">
      <span class="stage-brand">mock<i aria-hidden="true"></i>rift</span>
      <span class="stage-crumb">Payments</span>
      <span class="stage-live"><span class="dot" aria-hidden="true"></span>Live · rev 3</span>
      <span class="stage-note">Interactive preview</span>
    </div>
    <div class="stage-body">
      <div class="stage-panel split-agent" role="tabpanel" id="stage-p-agent" aria-labelledby="stage-t-agent">
        <div class="pane">
          <div class="pane-head">
            <span class="mono"><span class="m-post">POST</span> /transfers</span>
            <span class="tag tag-amber" data-stage-saved-label>Added by the agent · Not saved yet</span>
            <span class="pane-actions js-only">
              <button type="button" class="btn btn-sm btn-primary" data-stage-save>Save</button>
              <button type="button" class="btn btn-sm btn-quiet" data-stage-unsave hidden>Reset</button>
            </span>
          </div>
          <p class="pane-label">Response <span class="mono s-ok">201</span></p>
          ${json(`{
  "transferId": "{{record.id}}",
  "status": "{{record.state}}",
  "amount": "{{record.amount}}"
}`)}
        </div>
        <div class="pane pane-chat">
          <p class="bubble bubble-user">Add a 402 insufficient-balance case and reset session ci-48</p>
          <p class="bubble bubble-agent">Proposed the endpoint tab on the left. Ready to clear session ci-48 once you approve.</p>
          <div class="approval" data-stage-approval>
            <p class="approval-title">Reset session <code>ci-48</code></p>
            <p class="approval-sub mono">reset_session · 3 records, 1 pending change</p>
            <div class="approval-actions js-only" data-stage-actions>
              <button type="button" class="btn btn-sm btn-primary" data-stage-allow>Allow</button>
              <button type="button" class="btn btn-sm" data-stage-deny>Deny</button>
            </div>
            <p class="approval-out" aria-live="polite"><span data-stage-outcome>Waiting for your answer</span> <button type="button" class="link-btn js-only" data-stage-reset hidden>Reset</button></p>
          </div>
        </div>
      </div>

      <div class="stage-panel split-even" role="tabpanel" id="stage-p-state" aria-labelledby="stage-t-state" hidden>
        <div class="pane">
          <div class="url-bar"><span class="m-post">POST</span><span class="mono url"><span class="muted">/s/payments</span>/transfers</span><button type="button" class="btn btn-sm btn-primary js-only" data-stage-send>Send</button></div>
          <p class="pane-label mono">Mockrift-Session: <span class="amber">ci-pr-48</span></p>
          <p class="pane-label">Response <span class="mono s-ok">201 Created</span></p>
          ${json(`{
  "transferId": "rec_c9f44fef",
  "status": "PROCESSING",
  "amount": 2500
}`)}
        </div>
        <div class="pane">
          <ol class="timeline" data-stage-timeline>
            <li class="done"><span class="t-dot" aria-hidden="true"></span><span class="mono">PROCESSING</span><span class="muted">created by the call</span></li>
            <li class="done"><span class="t-dot" aria-hidden="true"></span><span class="mono muted">after 10 s</span><span class="t-bar" aria-hidden="true"><span data-stage-bar></span></span></li>
            <li class="done" data-stage-success><span class="t-dot" aria-hidden="true"></span><span class="mono s-ok">SUCCESS</span><span class="muted">timer fired</span></li>
          </ol>
          <div class="hook done" data-stage-hook>
            <p class="hook-title"><span class="mono">transfer.completed</span><span class="mono s-ok">200 OK</span></p>
            <p class="mono muted">Mockrift-Event-Id: evt_7f3a91c2</p>
            <p class="mono muted">Mockrift-Signature: HMAC-SHA256</p>
          </div>
          <p class="pane-foot muted">The 10 s timer is shortened here so you can watch it.</p>
        </div>
      </div>

      <div class="stage-panel scen" role="tabpanel" id="stage-p-scenarios" aria-labelledby="stage-t-scenarios" hidden>
        <div class="scen-head">
          <span class="mono muted">Mockrift-Scenario for ci-pr-48</span>
          <span class="seg" role="radiogroup" aria-label="Mockrift-Scenario for ci-pr-48" data-stage-scenario>
            <button type="button" role="radio" aria-checked="true" data-value="insufficient-balance">insufficient-balance</button><button type="button" role="radio" aria-checked="false" tabindex="-1" data-value="off">off</button>
          </span>
        </div>
        <div class="scen-grid">
          <div class="session">
            <p class="session-name mono">Mockrift-Session: <span class="amber">ci-pr-48</span></p>
            <p class="session-hdr mono muted" data-stage-scen-hdr>Mockrift-Scenario: insufficient-balance</p>
            <p class="session-res mono" data-stage-scen-res><span class="s-err">402</span> insufficient_balance</p>
          </div>
          <div class="session">
            <p class="session-name mono">Mockrift-Session: <span class="amber">ci-pr-49</span></p>
            <p class="session-hdr mono muted">(no scenario)</p>
            <p class="session-res mono"><span class="s-ok">201</span> PROCESSING</p>
          </div>
        </div>
        <p class="pane-foot muted">Same endpoint, two sessions. A scenario on one call never leaks into another.</p>
      </div>
    </div>
  </div>
</div>`;
}

function spotlight(r: string): string {
  const prompts: Tab[] = [
    { id: "draft", title: "Draft a payout API with a failed webhook", sub: "" },
    { id: "debug", title: "Why did POST /transfers return 404?", sub: "" },
    { id: "reset", title: "Reset session ci-pr-48 before my next run", sub: "" },
  ];
  const panel = (id: string, tool: string, lines: string[], result: string, status: string, first = false) =>
    `<div class="spot-card" role="tabpanel" id="spot-p-${id}" aria-labelledby="spot-t-${id}"${first ? "" : " hidden"}>
      <div class="spot-col">
        <p class="spot-label">What the agent does</p>
        <p class="tool mono">${esc(tool)}</p>
        ${lines.map((l) => `<p>${esc(l)}</p>`).join("")}
      </div>
      <div class="spot-col spot-result">
        <p class="spot-label">What changes</p>
        ${result}
        <p class="spot-status"><span class="dot" aria-hidden="true"></span>${esc(status)}</p>
      </div>
    </div>`;
  return `<section class="spot" aria-labelledby="spot-h">
  <div class="wrap">
    <div class="sec-intro">
      <h2 id="spot-h">Ask the agent. Stay in control.</h2>
      <p class="muted">Connect your own model. Proposals open as unsaved tabs, and runtime actions wait for your click.</p>
    </div>
    <div data-spot>
      ${tabs("spot", "Example agent prompts", prompts, "prompt-tabs")}
      ${panel(
        "draft",
        "propose_items",
        ["Reads your mock, then drafts the endpoint, its resource and a failure scenario.", "Each draft opens as its own tab for you to review and edit."],
        `<div class="chips"><span class="chip mono"><span class="m-post">POST</span> /payouts</span><span class="chip mono">Scenario: payout-failed</span></div>`,
        "Nothing saved until you press Save",
        true,
      )}
      ${panel(
        "debug",
        "read_traffic · explain_call",
        ["Finds the call in Traffic and compares it with every endpoint in the mock.", "Answers with the closest match and why it missed."],
        `<div class="diff mono"><p><span class="muted">Called:</span> <span class="s-err">POST /v1/transfers</span></p><p><span class="muted">Closest:</span> <span class="s-ok">POST /transfers</span></p></div>`,
        "Explained from live Traffic",
      )}
      ${panel(
        "reset",
        "reset_session",
        ["Clears the records and pending changes for one session only.", "Runtime actions show an approval card before anything runs."],
        `<div class="guard mono"><p><span class="muted">Session:</span> ci-pr-48</p><p><span class="muted">Action:</span> reset_session</p></div>`,
        "Waits for Allow or Deny · Shared data always asks",
      )}
    </div>
    <p class="providers mono">Works with OpenAI · Anthropic · Google · OpenAI-compatible · Zero LLM on the mock serving path</p>
    <p class="providers-link"><a href="${r}docs/agent-and-security/">Read the agent guide →</a></p>
  </div>
</section>`;
}

function gallery(r: string): string {
  const shots = [
    {
      id: "editor",
      title: "Endpoint editor",
      cap: "Edit responses, templates, preview results, and live endpoint traffic side by side.",
      dark: "screenshot-dark.png",
      light: "screenshot-light.png",
      alt: "The Mockrift endpoint editor with a POST /transfers endpoint, its responses and template body, a Send preview result, and recent calls to the endpoint.",
    },
    {
      id: "traffic",
      title: "Live traffic",
      cap: "Inspect calls, state transitions, and webhook deliveries across every session.",
      dark: "screenshot-traffic-dark.png",
      light: "screenshot-traffic-light.png",
      alt: "The Mockrift Traffic page listing calls to the Payments mock, a PROCESSING to SUCCESS state change, and delivered transfer.completed webhooks.",
    },
    {
      id: "scenarios",
      title: "Scenarios",
      cap: "Copy per-call header values or flip a failure on for everyone with a timer.",
      dark: "screenshot-scenarios-dark.png",
      light: "screenshot-scenarios-light.png",
      alt: "The Mockrift Scenarios page with scenarios from two mocks and Insufficient balance turned on for everyone, shown in the bottom status bar.",
    },
  ];
  const img = (file: string, cls: string, alt: string) =>
    `<img class="shot-img ${cls}" src="${r}assets/img/${file}" alt="${esc(alt)}" width="1440" height="900" loading="lazy" decoding="async">`;
  return `<section class="gallery" aria-labelledby="gallery-h">
  <div class="wrap">
    <div class="sec-intro">
      <h2 id="gallery-h">Inside the workbench.</h2>
      <p class="muted">Real screens from the self-hosted web app, matching your theme.</p>
    </div>
    <div class="gallery-shell" data-gallery>
      ${tabs("shot", "Workbench screens", shots.map((s) => ({ id: s.id, title: s.title, sub: "" })), "shot-tabs")}
      ${shots
        .map(
          (s, i) => `<div class="shot-panel" role="tabpanel" id="shot-p-${s.id}" aria-labelledby="shot-t-${s.id}"${i ? " hidden" : ""}>
        <button type="button" class="shot-trigger" data-lightbox-open data-title="${esc(s.title)}" aria-label="Expand ${esc(s.title)} screenshot">
          ${img(s.dark, "shot-dark", s.alt)}
          ${img(s.light, "shot-light", s.alt)}
          <span class="shot-zoom js-only" aria-hidden="true">Expand</span>
        </button>
        <p class="shot-cap muted">${esc(s.cap)}</p>
      </div>`,
        )
        .join("\n      ")}
    </div>
  </div>
</section>`;
}

function lightbox(): string {
  return `<dialog class="lightbox" data-lightbox aria-label="Full-size screenshot">
  <form method="dialog" class="lightbox-bar">
    <p class="lightbox-title" data-lightbox-title></p>
    <button type="submit" class="lightbox-close" aria-label="Close screenshot">Esc</button>
  </form>
  <img class="lightbox-img" data-lightbox-img alt="">
</dialog>`;
}

function pillars(r: string): string {
  const items = [
    {
      title: "Stateful resources",
      text: "Records transition on timers, calls, or scenarios, backed by PostgreSQL across restarts.",
      href: `${r}docs/mocks-and-state/`,
      icon: icon(`<rect x="3" y="3" width="14" height="4" rx="1"/><rect x="3" y="9" width="14" height="4" rx="1"/><path d="M6 15v2h8v-2"/>`),
    },
    {
      title: "Per-call and team scenarios",
      text: "Trigger 402s, timeouts, or dropped webhooks for one header or for everyone.",
      href: `${r}docs/scenarios-and-sessions/`,
      icon: icon(`<path d="M3 5h9M3 10h14M3 15h6"/><circle cx="14.5" cy="5" r="2"/><circle cx="11.5" cy="15" r="2"/>`),
    },
    {
      title: "Signed webhooks",
      text: "HMAC-SHA256 signatures, stable event ids, backoff retries, and default-deny host allowlists.",
      href: `${r}docs/webhooks/`,
      icon: icon(`<path d="M10 2.5l6 2.5v4.5c0 3.8-2.6 6.6-6 8-3.4-1.4-6-4.2-6-8V5z"/><path d="M7.2 10l2 2 3.6-4"/>`),
    },
    {
      title: "CI-ready and self-hosted",
      text: "Isolated Mockrift-Session runs, OpenAPI and Postman import and export, paired with PostgreSQL via Docker Compose.",
      href: `${r}docs/ci-and-import/`,
      icon: icon(`<rect x="2.5" y="4" width="15" height="12" rx="1.5"/><path d="M6 8.5l2.5 2-2.5 2M10.5 12.5h3.5"/>`),
    },
  ];
  return `<section class="pillars" aria-labelledby="pillars-h">
  <div class="wrap">
    <div class="sec-intro">
      <h2 id="pillars-h">Built for deterministic integration tests.</h2>
      <p class="muted">Everything works with or without a model.</p>
    </div>
    <ul class="pillar-grid">${items
      .map(
        (p) => `
      <li class="pillar">
        ${p.icon}
        <h3>${esc(p.title)}</h3>
        <p>${esc(p.text)}</p>
        <a href="${p.href}" aria-label="Learn more about ${esc(p.title.toLowerCase())}">Learn more →</a>
      </li>`,
      )
      .join("")}
    </ul>
  </div>
</section>`;
}

export function landingBody(ctx: Ctx): string {
  const r = ctx.root;
  return `<section class="hero" aria-labelledby="hero-h">
  <div class="wrap">
    <div class="hero-head">
      <h1 id="hero-h">API mocking with an agent built in.</h1>
      <p class="lede">Describe, test, and debug stateful mocks with an AI agent. Serve every call deterministically in CI.</p>
      <div class="hero-cta">
        <a class="btn btn-primary btn-lg" href="${r}docs/quick-start/">Get started</a>
        <a class="btn btn-ghost btn-lg" href="${REPO}">View on GitHub →</a>
      </div>
    </div>
    ${stage()}
  </div>
</section>

${spotlight(r)}

${gallery(r)}

${pillars(r)}

<section class="closing" aria-labelledby="closing-h">
  <div class="wrap closing-inner">
    <h2 id="closing-h">Run Mockrift in two minutes.</h2>
    <p class="muted">One app container plus PostgreSQL via Docker Compose. Open source under Apache-2.0.</p>
    <div class="cmd-pill">${copyBlock(highlight("docker pull ghcr.io/glennprays/mockrift:latest", "bash"))}</div>
    <div class="hero-cta">
      <a class="btn btn-primary btn-lg" href="${r}docs/quick-start/">Read the quick start</a>
      <a class="btn btn-ghost btn-lg" href="${r}docs/">Browse docs</a>
    </div>
  </div>
</section>

${lightbox()}`;
}

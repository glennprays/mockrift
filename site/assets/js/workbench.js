// Scripted preview of the workbench in the hero. Everything here is simulated in the page; nothing calls a server.
// Auto-plays a short tour until the visitor interacts, scrolls it away or hides the tab. With reduced motion the
// settled state rendered by the server stays as it is and only explicit clicks change it.
(function () {
  var wb = document.querySelector("[data-wb]");
  if (!wb) return;
  var reduce = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  var $ = function (sel) { return wb.querySelector(sel); };
  var tabs = Array.prototype.slice.call(wb.querySelectorAll('[role="tab"]'));
  var traffic = $("[data-wb-traffic]");
  var clock = { h: 9, m: 14, s: 20 };
  var timers = [];
  var later = function (fn, ms) { timers.push(setTimeout(fn, reduce ? 0 : ms)); };
  var clearTimers = function () { timers.forEach(clearTimeout); timers = []; };

  function now() {
    clock.s += 1 + Math.floor(Math.random() * 3);
    if (clock.s >= 60) { clock.s -= 60; clock.m += 1; }
    var p = function (n) { return (n < 10 ? "0" : "") + n; };
    return p(clock.h) + ":" + p(clock.m) + ":" + p(clock.s);
  }
  function row(session, kind, kindClass, what, result, resultClass) {
    var li = document.createElement("li");
    li.className = reduce ? "" : "new";
    [[now(), "t-time"], [session, "t-session"], [kind, kindClass], [what, "t-what"], [result, resultClass]].forEach(function (c) {
      var span = document.createElement("span");
      span.className = c[1];
      span.textContent = c[0];
      li.appendChild(span);
    });
    traffic.appendChild(li);
    while (traffic.children.length > 4) traffic.removeChild(traffic.firstElementChild);
  }

  // ---- tabs (WAI-ARIA tabs pattern) ----
  function select(tab, focus) {
    tabs.forEach(function (t) {
      var on = t === tab;
      t.setAttribute("aria-selected", String(on));
      t.tabIndex = on ? 0 : -1;
      document.getElementById(t.getAttribute("aria-controls")).hidden = !on;
    });
    if (focus) tab.focus();
  }
  tabs.forEach(function (t, i) {
    t.addEventListener("click", function () { stop(); select(t, false); enter(t.id); });
    t.addEventListener("keydown", function (e) {
      var next = e.key === "ArrowRight" ? i + 1 : e.key === "ArrowLeft" ? i - 1 : e.key === "Home" ? 0 : e.key === "End" ? tabs.length - 1 : null;
      if (next === null) return;
      e.preventDefault();
      stop();
      var target = tabs[(next + tabs.length) % tabs.length];
      select(target, true);
      enter(target.id);
    });
  });
  function enter(id) {
    if (id === "wbt-state") runState();
    if (id === "wbt-scenario") runBoth();
  }

  // ---- 1. endpoint and Send ----
  var scenario = "";
  var seq = 0;
  var radios = wb.querySelectorAll("[data-wb-scenario]");
  radios.forEach(function (r) {
    r.addEventListener("click", function () { stop(); setScenario(r.dataset.wbScenario); });
  });
  function setScenario(value) {
    scenario = value;
    radios.forEach(function (r) { r.setAttribute("aria-checked", String(r.dataset.wbScenario === value)); });
  }
  function send() {
    var result = $("[data-wb-result]");
    var code = $("[data-wb-code]");
    var body = $("[data-wb-body]");
    var id = "rec_" + (0x5a3f10 + (++seq) * 7919).toString(16) + "e2";
    if (scenario) {
      code.textContent = "402";
      code.className = "s-err";
      $("[data-wb-took]").textContent = (80 + Math.floor(Math.random() * 30)) + " ms";
      body.textContent = '{\n  "error": "insufficient_balance",\n  "message": "Balance is lower than 150000"\n}';
      row("ci-pr-48", "POST", "m-post", "/transfers insufficient-balance", "402", "s-err");
    } else {
      code.textContent = "201";
      code.className = "s-ok";
      $("[data-wb-took]").textContent = (120 + Math.floor(Math.random() * 40)) + " ms";
      body.textContent = '{\n  "transferId": "' + id + '",\n  "status": "PROCESSING",\n  "amount": "150000"\n}';
      row("ci-pr-48", "POST", "m-post", "/transfers", "201", "s-ok");
    }
    result.classList.remove("flash");
    void result.offsetWidth;
    if (!reduce) result.classList.add("flash");
  }
  $("[data-wb-send]").addEventListener("click", function () { stop(); send(); });

  // ---- 2. state change and webhook ----
  var states = wb.querySelectorAll("[data-wb-states] li");
  var progress = $("[data-wb-progress]");
  var hook = $("[data-wb-hook]");
  var running = false;
  function runState() {
    if (running) return;
    running = true;
    states[1].className = "done";
    states[2].className = "todo";
    hook.classList.add("todo");
    progress.style.transition = "none";
    progress.style.transform = "scaleX(0)";
    void progress.offsetWidth;
    progress.style.transition = reduce ? "none" : "transform 1.8s linear";
    progress.style.transform = "scaleX(1)";
    later(function () {
      states[2].className = "done";
      row("ci-pr-48", "STATE", "m-get", "PROCESSING → SUCCESS", "done", "muted");
      later(function () {
        hook.classList.remove("todo");
        row("ci-pr-48", "HOOK", "m-get", "transfer.completed → receiver", "200", "s-ok");
        running = false;
      }, 450);
    }, 1800);
  }
  $("[data-wb-replay]").addEventListener("click", function () { stop(); runState(); });

  // ---- 3. two sessions, one scenario ----
  var lanes = wb.querySelectorAll(".wb-lane");
  function runBoth() {
    lanes.forEach(function (l) { l.classList.add("pending"); });
    later(function () {
      lanes[0].classList.remove("pending");
      row("ci-pr-48", "POST", "m-post", "/transfers insufficient-balance", "402", "s-err");
    }, 300);
    later(function () {
      lanes[1].classList.remove("pending");
      row("ci-pr-49", "POST", "m-post", "/transfers", "201", "s-ok");
    }, 420);
  }
  $("[data-wb-both]").addEventListener("click", function () { stop(); runBoth(); });

  // ---- 4. agent approval ----
  var actions = $("[data-wb-actions]");
  var outcome = $("[data-wb-outcome]");
  var again = $("[data-wb-again]");
  function resetCard() {
    actions.hidden = false;
    outcome.className = "wb-card-out";
    outcome.textContent = "Waiting for Allow or Deny. Nothing runs before a click.";
    again.hidden = true;
  }
  function decide(allow) {
    actions.hidden = true;
    again.hidden = false;
    if (allow) {
      outcome.className = "wb-card-out ok";
      outcome.textContent = "Done · 3 records removed · Agent, approved by you";
      row("ci-pr-48", "RESET", "m-del", "session reset by the agent", "ok", "muted");
    } else {
      outcome.className = "wb-card-out";
      outcome.textContent = "Denied · Nothing was run";
    }
  }
  $("[data-wb-allow]").addEventListener("click", function () { stop(); decide(true); });
  $("[data-wb-deny]").addEventListener("click", function () { stop(); decide(false); });
  again.addEventListener("click", function () { stop(); resetCard(); });
  resetCard();

  // ---- auto tour ----
  var touring = false;
  var visible = true;
  var step = 0;
  var tour = [
    function () { select(tabs[0]); setScenario(""); send(); },
    function () { setScenario("insufficient-balance"); send(); },
    function () { select(tabs[1]); runState(); },
    function () { select(tabs[2]); runBoth(); },
    function () { select(tabs[3]); resetCard(); },
    function () { decide(true); },
  ];
  function tick() {
    if (!touring || !visible || document.hidden) return;
    tour[step % tour.length]();
    step++;
    later(tick, 3500);
  }
  function stop() {
    if (!touring) return;
    touring = false;
    clearTimers();
    running = false;
  }
  ["pointerdown", "keydown", "focusin", "pointerenter"].forEach(function (ev) { wb.addEventListener(ev, stop); });
  document.addEventListener("visibilitychange", function () { if (document.hidden) stop(); });
  if ("IntersectionObserver" in window) {
    new IntersectionObserver(function (entries) {
      visible = entries[0].isIntersecting;
      if (!visible) stop();
    }).observe(wb);
  }
  if (!reduce) {
    touring = true;
    later(tick, 1600);
  }
})();

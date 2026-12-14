// Landing page: the hero stage views and the agent prompt spotlight. Everything is user-driven; nothing auto-plays.
(function () {
  var reduce = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;

  // WAI-ARIA tabs: click plus ArrowLeft/ArrowRight/Home/End, with roving tabindex.
  function tabs(root) {
    var list = Array.prototype.slice.call(root.querySelectorAll('[role="tab"]'));
    function select(tab, focus) {
      list.forEach(function (t) {
        var on = t === tab;
        t.setAttribute("aria-selected", String(on));
        t.tabIndex = on ? 0 : -1;
        document.getElementById(t.getAttribute("aria-controls")).hidden = !on;
      });
      if (focus) tab.focus();
    }
    list.forEach(function (t, i) {
      t.addEventListener("click", function () { select(t, false); });
      t.addEventListener("keydown", function (e) {
        var n = { ArrowLeft: i - 1, ArrowRight: i + 1, Home: 0, End: list.length - 1 }[e.key];
        if (n === undefined) return;
        e.preventDefault();
        select(list[(n + list.length) % list.length], true);
      });
    });
  }
  document.querySelectorAll("[data-stage], [data-spot], [data-gallery]").forEach(tabs);

  // Gallery: open the screenshot shown for the current theme at full size.
  var lightbox = document.querySelector("[data-lightbox]");
  if (lightbox && typeof lightbox.showModal === "function") {
    var full = lightbox.querySelector("[data-lightbox-img]");
    var title = lightbox.querySelector("[data-lightbox-title]");
    document.querySelectorAll("[data-lightbox-open]").forEach(function (btn) {
      btn.addEventListener("click", function () {
        var light = document.documentElement.dataset.theme === "light";
        var shot = btn.querySelector(light ? ".shot-light" : ".shot-dark");
        full.src = shot.currentSrc || shot.src;
        full.alt = shot.alt;
        title.textContent = btn.dataset.title;
        lightbox.showModal();
      });
    });
    lightbox.addEventListener("click", function (e) { if (e.target === lightbox) lightbox.close(); });
  }

  function q(sel) { return document.querySelector(sel); }

  // View 1: save the proposed endpoint tab.
  var save = q("[data-stage-save]");
  var unsave = q("[data-stage-unsave]");
  var savedLabel = q("[data-stage-saved-label]");
  function setSaved(saved) {
    savedLabel.textContent = saved ? "Saved · rev 4" : "Added by the agent · Not saved yet";
    savedLabel.className = "tag " + (saved ? "tag-saved" : "tag-amber");
    save.hidden = saved;
    unsave.hidden = !saved;
    (saved ? unsave : save).focus();
  }
  if (save) {
    save.addEventListener("click", function () { setSaved(true); });
    unsave.addEventListener("click", function () { setSaved(false); });
  }

  // View 1: approval card.
  var actions = q("[data-stage-actions]");
  var outcome = q("[data-stage-outcome]");
  var reset = q("[data-stage-reset]");
  function answer(text, cls) {
    outcome.textContent = text;
    outcome.parentNode.className = "approval-out" + (cls ? " " + cls : "");
    actions.hidden = !!cls;
    reset.hidden = !cls;
    if (cls) reset.focus();
    else q("[data-stage-allow]").focus();
  }
  if (actions) {
    q("[data-stage-allow]").addEventListener("click", function () { answer("Done · 3 records removed", "ok"); });
    q("[data-stage-deny]").addEventListener("click", function () { answer("Denied · Nothing was run", "no"); });
    reset.addEventListener("click", function () { answer("Waiting for your answer", ""); });
  }

  // View 2: replay PROCESSING -> SUCCESS and the signed webhook.
  var send = q("[data-stage-send]");
  var bar = q("[data-stage-bar]");
  var success = q("[data-stage-success]");
  var hook = q("[data-stage-hook]");
  var timer = 0;
  function settle() {
    timer = 0;
    bar.style.transition = "none";
    bar.style.transform = "scaleX(1)";
    success.classList.add("done");
    hook.classList.add("done");
  }
  if (send) {
    bar.style.transformOrigin = "left";
    send.addEventListener("click", function () {
      clearTimeout(timer);
      success.classList.remove("done");
      hook.classList.remove("done");
      if (reduce) { settle(); return; }
      bar.style.transition = "none";
      bar.style.transform = "scaleX(0)";
      void bar.offsetWidth;
      bar.style.transition = "transform 1.4s linear";
      bar.style.transform = "scaleX(1)";
      timer = setTimeout(settle, 1400);
    });
  }

  // View 3: Mockrift-Scenario on ci-pr-48 only.
  var seg = q("[data-stage-scenario]");
  if (seg) {
    var radios = Array.prototype.slice.call(seg.querySelectorAll('[role="radio"]'));
    var hdr = q("[data-stage-scen-hdr]");
    var res = q("[data-stage-scen-res]");
    var pick = function (r, focus) {
      radios.forEach(function (b) {
        b.setAttribute("aria-checked", String(b === r));
        b.tabIndex = b === r ? 0 : -1;
      });
      var on = r.dataset.value !== "off";
      hdr.textContent = on ? "Mockrift-Scenario: insufficient-balance" : "(no scenario)";
      res.innerHTML = on ? '<span class="s-err">402</span> insufficient_balance' : '<span class="s-ok">201</span> PROCESSING';
      if (focus) r.focus();
    };
    radios.forEach(function (r, i) {
      r.addEventListener("click", function () { pick(r, false); });
      r.addEventListener("keydown", function (e) {
        if (!/^Arrow/.test(e.key)) return;
        e.preventDefault();
        pick(radios[(i + 1) % radios.length], true);
      });
    });
  }
})();

// Copy buttons on code blocks (only where the Clipboard API exists) and the search dialog (button, "/" or Ctrl/Cmd+K).
(function () {
  var script = document.currentScript;
  var root = (script && script.dataset.root) || "";

  if (navigator.clipboard && window.isSecureContext) {
    var live = document.createElement("div");
    live.className = "visually-hidden";
    live.setAttribute("aria-live", "polite");
    document.body.appendChild(live);
    document.querySelectorAll(".code").forEach(function (block) {
      var code = block.querySelector("pre code") || block.querySelector("pre");
      if (!code) return;
      var btn = document.createElement("button");
      btn.type = "button";
      btn.className = "copy";
      btn.textContent = "Copy";
      btn.setAttribute("aria-label", "Copy code");
      btn.addEventListener("click", function () {
        navigator.clipboard.writeText(code.innerText.replace(/\n$/, "")).then(function () {
          btn.textContent = "Copied";
          live.textContent = "Copied to clipboard";
          setTimeout(function () { btn.textContent = "Copy"; live.textContent = ""; }, 1600);
        }, function () {
          btn.textContent = "Copy failed";
        });
      });
      block.appendChild(btn);
    });
  }

  var dialog = document.querySelector("[data-search]");
  if (!dialog || typeof dialog.showModal !== "function") return;
  var input = dialog.querySelector("[data-search-input]");
  var list = dialog.querySelector("[data-search-results]");
  var index = null;
  var selected = -1;

  function load() {
    if (index) return Promise.resolve(index);
    return fetch(root + "assets/search-index.json").then(function (r) { return r.json(); }).then(function (data) {
      index = data;
      return data;
    });
  }
  function escapeHtml(s) {
    return s.replace(/[&<>"']/g, function (c) { return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]; });
  }
  function highlight(text, terms) {
    var out = escapeHtml(text);
    terms.forEach(function (t) {
      out = out.replace(new RegExp("(" + t.replace(/[.*+?^${}()|[\]\\]/g, "\\$&") + ")", "ig"), "<mark>$1</mark>");
    });
    return out;
  }
  function snippet(text, term) {
    var i = text.toLowerCase().indexOf(term);
    if (i < 0) return "";
    var start = Math.max(0, i - 50);
    return (start > 0 ? "…" : "") + text.slice(start, i + 90) + "…";
  }
  function search(q) {
    var terms = q.toLowerCase().split(/\s+/).filter(Boolean);
    if (!terms.length) return [];
    var hits = [];
    index.forEach(function (doc) {
      var hay = (doc.title + " " + doc.description + " " + doc.text).toLowerCase();
      if (!terms.every(function (t) { return hay.indexOf(t) >= 0; })) return;
      var score = terms.reduce(function (s, t) {
        return s + (doc.title.toLowerCase().indexOf(t) >= 0 ? 10 : 0) + (doc.description.toLowerCase().indexOf(t) >= 0 ? 4 : 0);
      }, 0);
      var heading = doc.headings.find(function (h) { return terms.every(function (t) { return h.text.toLowerCase().indexOf(t) >= 0; }); });
      hits.push({ doc: doc, score: score + (heading ? 6 : 0), heading: heading, snip: snippet(doc.text, terms[0]) });
    });
    return hits.sort(function (a, b) { return b.score - a.score; }).slice(0, 8);
  }
  function render() {
    var q = input.value.trim();
    selected = -1;
    if (!q) { list.innerHTML = ""; return; }
    var terms = q.toLowerCase().split(/\s+/).filter(Boolean);
    var results = search(q);
    if (!results.length) {
      list.innerHTML = '<li class="empty">No results for “' + escapeHtml(q) + '”.</li>';
      return;
    }
    list.innerHTML = results.map(function (r) {
      var url = root + r.doc.url + (r.heading ? "#" + r.heading.id : "");
      var title = r.doc.title + (r.heading ? " › " + r.heading.text : "");
      return '<li><a href="' + url + '"><span class="r-title">' + highlight(title, terms) + '</span><span class="r-sub">' + highlight(r.snip || r.doc.description, terms) + "</span></a></li>";
    }).join("");
  }
  function move(delta) {
    var links = list.querySelectorAll("a");
    if (!links.length) return;
    selected = (selected + delta + links.length) % links.length;
    links.forEach(function (a, i) { a.setAttribute("aria-selected", String(i === selected)); });
    links[selected].scrollIntoView({ block: "nearest" });
  }
  function open() {
    if (dialog.open) return;
    dialog.showModal();
    input.select();
    load().then(render, function () { list.innerHTML = '<li class="empty">Search is unavailable.</li>'; });
  }
  document.querySelectorAll("[data-search-open]").forEach(function (b) { b.addEventListener("click", open); });
  document.addEventListener("keydown", function (e) {
    var typing = /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName) || e.target.isContentEditable;
    if ((e.key === "k" && (e.metaKey || e.ctrlKey)) || (e.key === "/" && !typing)) {
      e.preventDefault();
      open();
    }
  });
  input.addEventListener("input", render);
  input.addEventListener("keydown", function (e) {
    if (e.key === "ArrowDown") { e.preventDefault(); move(1); }
    else if (e.key === "ArrowUp") { e.preventDefault(); move(-1); }
    else if (e.key === "Enter") {
      var links = list.querySelectorAll("a");
      var target = links[selected >= 0 ? selected : 0];
      if (target) { e.preventDefault(); location.href = target.href; dialog.close(); }
    }
  });
  dialog.addEventListener("keydown", function (e) { if (e.key === "Escape") { e.preventDefault(); dialog.close(); } });
  dialog.addEventListener("click", function (e) { if (e.target === dialog) dialog.close(); });
  list.addEventListener("click", function (e) { if (e.target.closest("a")) dialog.close(); });
})();

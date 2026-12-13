import { esc } from "./html";

export const SITE_URL = "https://mockrift.glennprays.com";
export const REPO = "https://github.com/glennprays/mockrift";

export type Ctx = {
  /** Prefix from the page to the site root: "", "../", "../../", or "/" for pages served at any depth (404). */
  root: string;
  /** The latest release tag, or a dev label before the first release, and where it links. */
  version: { label: string; href: string };
};

export const mark = (size = 22) =>
  `<svg class="mark" viewBox="0 0 48 48" width="${size}" height="${size}" aria-hidden="true" focusable="false">` +
  `<rect x="0.5" y="0.5" width="47" height="47" rx="8" fill="#262626" stroke="#353535"/>` +
  `<polygon points="10,11 27.31,11 14.6,33 10,33" fill="#e6e6e6"/>` +
  `<polygon points="33.4,15 38,15 38,37 20.69,37" fill="#e6e6e6"/>` +
  `<line x1="34.39" y1="6" x2="13.61" y2="42" stroke="#e8b84a" stroke-width="3"/></svg>`;

export const wordmark = () => `<span class="wordmark">mock<i aria-hidden="true"></i>rift</span>`;

/** Copyable command or snippet; the copy button is added by docs.js only where the Clipboard API exists. */
export const copyBlock = (code: string, label = "") =>
  `<div class="code"${label ? ` data-label="${esc(label)}"` : ""}><pre><code>${code}</code></pre></div>`;

export function page(ctx: Ctx, o: { title: string; description: string; path: string; body: string; css: string[]; scripts?: string[]; bodyClass?: string }): string {
  const r = ctx.root;
  const fullTitle = o.path === "/" ? o.title : `${o.title} · Mockrift`;
  const url = SITE_URL + o.path;
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(fullTitle)}</title>
<meta name="description" content="${esc(o.description)}">
<link rel="canonical" href="${url}">
<meta property="og:type" content="website">
<meta property="og:site_name" content="Mockrift">
<meta property="og:title" content="${esc(fullTitle)}">
<meta property="og:description" content="${esc(o.description)}">
<meta property="og:url" content="${url}">
<meta property="og:image" content="${SITE_URL}/assets/img/og-image.png">
<meta property="og:image:width" content="1200">
<meta property="og:image:height" content="630">
<meta name="twitter:card" content="summary_large_image">
<meta name="theme-color" content="#1c1c1c">
<link rel="icon" href="${r}favicon.ico" sizes="any">
<link rel="icon" href="${r}favicon.svg" type="image/svg+xml">
<link rel="apple-touch-icon" href="${r}apple-touch-icon.png">
<link rel="preload" href="${r}assets/fonts/ibm-plex-sans-latin-400-normal.woff2" as="font" type="font/woff2" crossorigin>
<link rel="preload" href="${r}assets/fonts/ibm-plex-mono-latin-400-normal.woff2" as="font" type="font/woff2" crossorigin>
<link rel="stylesheet" href="${r}styles/tokens.css">
${o.css.map((c) => `<link rel="stylesheet" href="${r}styles/${c}">`).join("\n")}
<script>document.documentElement.classList.add("js");try{if(localStorage.getItem("mockrift.site.theme")==="light")document.documentElement.dataset.theme="light"}catch(e){}</script>
</head>
<body${o.bodyClass ? ` class="${o.bodyClass}"` : ""}>
<a class="skip" href="#main">Skip to content</a>
${factStrip(ctx)}
${header(ctx)}
<main id="main">
${o.body}
</main>
${footer(ctx)}
${searchDialog()}
<script src="${r}assets/js/theme.js" defer></script>
<script src="${r}assets/js/docs.js" defer data-root="${r}"></script>
${(o.scripts ?? []).map((s) => `<script src="${r}assets/js/${s}" defer></script>`).join("\n")}
</body>
</html>
`;
}

function factStrip(ctx: Ctx): string {
  return `<div class="facts"><div class="wrap facts-inner">
  <span>Apache-2.0</span>
  <a href="${ctx.version.href}">${esc(ctx.version.label)}</a>
  <span>Java 25 · PostgreSQL 18</span>
  <span>Self-hosted</span>
  <button type="button" class="theme-toggle js-only" data-theme-toggle aria-pressed="false">Light theme</button>
</div></div>`;
}

function header(ctx: Ctx): string {
  const r = ctx.root;
  return `<header class="site-header"><div class="wrap header-inner">
  <a class="brand" href="${r || "./"}" aria-label="Mockrift home">${mark(22)}${wordmark()}</a>
  <a class="pill" href="${ctx.version.href}">${esc(ctx.version.label)}</a>
  <nav class="nav" aria-label="Main">
    <a href="${r}docs/">Docs</a>
    <a href="${r}docs/quick-start/">Quick start</a>
    <a href="${REPO}">GitHub</a>
  </nav>
  <button type="button" class="search-open js-only" data-search-open aria-label="Search the docs"><span>Search</span><kbd>/</kbd></button>
  <a class="btn btn-primary" href="${r}docs/quick-start/">Run locally</a>
</div></header>`;
}

function footer(ctx: Ctx): string {
  const r = ctx.root;
  return `<footer class="site-footer"><div class="wrap footer-grid">
  <div class="footer-brand">
    <a class="brand" href="${r || "./"}" aria-label="Mockrift home">${mark(22)}${wordmark()}</a>
    <p>Self-hosted API simulation workbench. Apache-2.0.</p>
  </div>
  <div>
    <h2>Documentation</h2>
    <ul>
      <li><a href="${r}docs/introduction/">Introduction</a></li>
      <li><a href="${r}docs/quick-start/">Quick start</a></li>
      <li><a href="${r}docs/webhooks/">Webhooks</a></li>
      <li><a href="${r}docs/ci-and-import/">CI and import</a></li>
    </ul>
  </div>
  <div>
    <h2>Project</h2>
    <ul>
      <li><a href="${REPO}">GitHub</a></li>
      <li><a href="${REPO}/releases">Releases</a></li>
      <li><a href="${REPO}/security/policy">Security</a></li>
      <li><a href="${REPO}/blob/main/contracts/management-openapi.yaml">OpenAPI contract</a></li>
    </ul>
  </div>
  <div>
    <h2>More tools</h2>
    <ul>
      <li><a href="https://waga.glennprays.com/">whatsapp-gateway</a></li>
      <li><a href="https://dbease.glennprays.com/">dbeasebackup</a></li>
    </ul>
  </div>
</div></footer>`;
}

function searchDialog(): string {
  return `<dialog class="search" data-search aria-label="Search the docs">
  <form method="dialog" class="search-form" role="search">
    <label class="visually-hidden" for="search-input">Search the docs</label>
    <input id="search-input" type="search" placeholder="Search the docs" autocomplete="off" spellcheck="false" data-search-input>
    <button type="submit" class="search-close" aria-label="Close search">Esc</button>
  </form>
  <ul class="search-results" data-search-results aria-live="polite"></ul>
</dialog>`;
}

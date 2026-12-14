/**
 * Builds the Mockrift website into ../_site (or the directory given as the first argument): the landing page, the
 * guides in content/docs, a search index, 404.html, fonts and brand assets. Colors and fonts come from the web app's
 * tokens.json, so the site and the app share one palette. Fails when an internal link or #fragment is broken.
 */
import { cpSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { compileDoc, type DocPage } from "./src/docs";
import { esc } from "./src/html";
import { landingBody } from "./src/landing";
import { REPO, page, type Ctx } from "./src/layout";
import { checkLinks } from "./src/links";
import { tokensCss, type Tokens } from "./src/tokens";
import { latestTag } from "./src/version";

const site = import.meta.dir;
const root = resolve(site, "..");

export function loadDocs(dir = join(site, "content/docs")): DocPage[] {
  return readdirSync(dir)
    .filter((f) => f.endsWith(".md"))
    .map((f) => compileDoc(f.slice(0, -3), readFileSync(join(dir, f), "utf8")))
    .sort((a, b) => a.order - b.order || a.slug.localeCompare(b.slug));
}

function docPage(ctx: Ctx, doc: DocPage, docs: DocPage[]): string {
  const i = docs.indexOf(doc);
  const prev = docs[i - 1];
  const next = docs[i + 1];
  const sidebar = docs
    .map((d) => `<li><a href="../${d.slug}/"${d === doc ? ' aria-current="page"' : ""}>${esc(d.title)}</a></li>`)
    .join("");
  const toc = doc.headings.length
    ? `<nav class="toc" aria-label="On this page"><h2>On this page</h2><ul>${doc.headings
        .map((h) => `<li class="d${h.depth}"><a href="#${h.id}">${esc(h.text)}</a></li>`)
        .join("")}</ul></nav>`
    : "";
  const pager = `<nav class="pager" aria-label="Previous and next">${
    prev ? `<a class="prev" href="../${prev.slug}/"><span>Previous</span>${esc(prev.title)}</a>` : "<span></span>"
  }${next ? `<a class="next" href="../${next.slug}/"><span>Next</span>${esc(next.title)}</a>` : "<span></span>"}</nav>`;
  const body = `<div class="wrap docs-grid">
  <nav class="docs-nav" aria-label="Guides"><h2>Guides</h2><ul>${sidebar}</ul></nav>
  <article class="doc">
    <p class="crumbs"><a href="../">Docs</a> / ${esc(doc.title)}</p>
    <h1>${esc(doc.title)}</h1>
    ${doc.description ? `<p class="doc-lede">${esc(doc.description)}</p>` : ""}
    ${doc.html}
    <p class="edit"><a href="${REPO}/blob/main/site/content/docs/${doc.slug}.md">Edit this page on GitHub</a></p>
    ${pager}
  </article>
  ${toc}
</div>`;
  return page(ctx, { title: doc.title, description: doc.description, path: `/docs/${doc.slug}/`, body, css: ["base.css", "docs.css"] });
}

function docsIndex(ctx: Ctx, docs: DocPage[]): string {
  const body = `<div class="wrap docs-index">
  <h1>Documentation</h1>
  <p class="doc-lede">Guides for running Mockrift and using it from tests. Start with the quick start; each page stands on its own.</p>
  <ol class="guide-list">${docs
    .map((d, n) => `<li><a href="${d.slug}/"><span class="n">${String(n + 1).padStart(2, "0")}</span><span class="t">${esc(d.title)}</span><span class="d">${esc(d.description)}</span></a></li>`)
    .join("")}</ol>
</div>`;
  return page(ctx, { title: "Documentation", description: "Guides for running Mockrift and using it from tests.", path: "/docs/", body, css: ["base.css", "docs.css"] });
}

function notFound(ctx: Ctx): string {
  const body = `<div class="wrap not-found"><p class="mono muted">404 · no endpoint matched</p><h1>That page does not exist.</h1><p><a class="btn btn-primary" href="/">Home</a> <a class="btn" href="/docs/">Documentation</a></p></div>`;
  return page(ctx, { title: "Not found", description: "This page does not exist.", path: "/404.html", body, css: ["base.css", "docs.css"] });
}

export function build(out: string): { pages: string[] } {
  rmSync(out, { recursive: true, force: true });
  mkdirSync(out, { recursive: true });

  const tag = latestTag(root);
  const version = tag ? { label: tag, href: `${REPO}/releases/tag/${tag}` } : { label: "v0.1.0-dev", href: `${REPO}/releases` };
  const at = (rootPrefix: string): Ctx => ({ root: rootPrefix, version });

  // assets
  const tokens = JSON.parse(readFileSync(join(root, "apps/web/src/styles/tokens/tokens.json"), "utf8")) as Tokens;
  mkdirSync(join(out, "styles"), { recursive: true });
  writeFileSync(join(out, "styles/tokens.css"), tokensCss(tokens));
  cpSync(join(site, "styles"), join(out, "styles"), { recursive: true });
  cpSync(join(site, "assets"), join(out, "assets"), { recursive: true });
  cpSync(join(root, "apps/web/src/assets/fonts"), join(out, "assets/fonts"), { recursive: true });
  for (const f of ["favicon.svg", "favicon.ico", "favicon-16x16.png", "favicon-32x32.png", "apple-touch-icon.png"]) {
    cpSync(join(root, "apps/web/public", f), join(out, f));
  }
  for (const f of [
    "mark.svg", "logo-dark.svg", "logo-light.svg", "logo.png",
    "screenshot-dark.png", "screenshot-light.png", "screenshot-traffic-dark.png", "screenshot-traffic-light.png",
    "screenshot-scenarios-dark.png", "screenshot-scenarios-light.png",
  ]) cpSync(join(root, "img", f), join(out, "assets/img", f));
  writeFileSync(join(out, ".nojekyll"), "");

  // pages
  const docs = loadDocs();
  const pages: string[] = ["/", "/docs/", "/404.html"];
  writeFileSync(
    join(out, "index.html"),
    page(at(""), {
      title: "Mockrift · API mocking with an agent built in",
      description: "Self-hosted API simulation workbench with an approval-gated AI agent, stateful resources, per-call scenarios, and signed webhooks.",
      path: "/",
      body: landingBody(at("")),
      css: ["base.css", "landing.css"],
      scripts: ["landing.js"],
      bodyClass: "landing",
    }),
  );
  mkdirSync(join(out, "docs"), { recursive: true });
  writeFileSync(join(out, "docs/index.html"), docsIndex(at("../"), docs));
  for (const doc of docs) {
    mkdirSync(join(out, "docs", doc.slug), { recursive: true });
    writeFileSync(join(out, "docs", doc.slug, "index.html"), docPage(at("../../"), doc, docs));
    pages.push(`/docs/${doc.slug}/`);
  }
  writeFileSync(join(out, "404.html"), notFound(at("/")));
  writeFileSync(
    join(out, "assets/search-index.json"),
    JSON.stringify(docs.map((d) => ({ url: `docs/${d.slug}/`, title: d.title, description: d.description, headings: d.headings.map((h) => ({ text: h.text, id: h.id })), text: d.text }))),
  );

  const broken = checkLinks(out, pages);
  if (broken.length) {
    throw new Error(`broken internal links:\n${broken.map((b) => `  ${b.page} -> ${b.href} (${b.reason})`).join("\n")}`);
  }
  return { pages };
}

if (import.meta.main) {
  const out = resolve(process.argv[2] ?? join(root, "_site"));
  const t0 = performance.now();
  const { pages } = build(out);
  console.log(`built ${pages.length} pages into ${out} in ${Math.round(performance.now() - t0)} ms; links ok`);
  if (!existsSync(join(out, "index.html"))) process.exit(1);
}

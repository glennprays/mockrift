import { afterAll, describe, expect, test } from "bun:test";
import { mkdtempSync, readFileSync, rmSync, writeFileSync, mkdirSync, existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { build, loadDocs } from "./build";
import { compileDoc, frontMatter } from "./src/docs";
import { highlight, slugify } from "./src/html";
import { checkLinks } from "./src/links";
import { tokensCss } from "./src/tokens";
import { pickTag } from "./src/version";

const out = mkdtempSync(join(tmpdir(), "mockrift-site-"));
const SHOTS = ["dark", "light", "traffic-dark", "traffic-light", "scenarios-dark", "scenarios-light"].map((s) => `assets/img/screenshot-${s}.png`);
afterAll(() => rmSync(out, { recursive: true, force: true }));

describe("build", () => {
  const { pages } = build(out);

  test("writes the landing page, every guide, the docs index, 404 and the search index", () => {
    const docs = loadDocs();
    expect(docs.map((d) => d.slug)).toEqual([
      "introduction", "quick-start", "docker-deployment", "configuration", "mocks-and-state", "scenarios-and-sessions", "webhooks", "ci-and-import",
      "agent-and-security", "troubleshooting",
    ]);
    for (const p of ["index.html", "404.html", "docs/index.html", ".nojekyll", "styles/tokens.css", "assets/img/og-image.png", "favicon.ico", ...SHOTS]) {
      expect(existsSync(join(out, p))).toBe(true);
    }
    for (const d of docs) expect(existsSync(join(out, "docs", d.slug, "index.html"))).toBe(true);
    const index = JSON.parse(readFileSync(join(out, "assets/search-index.json"), "utf8"));
    expect(index).toHaveLength(docs.length);
    expect(index[0].text.length).toBeGreaterThan(200);
    expect(pages).toContain("/docs/webhooks/");
  });

  test("self-hosts the fonts it references", () => {
    const css = readFileSync(join(out, "styles/base.css"), "utf8");
    for (const m of css.matchAll(/url\("\.\.\/(assets\/fonts\/[^"]+)"\)/g)) expect(existsSync(join(out, m[1]))).toBe(true);
    expect(existsSync(join(out, "assets/fonts/OFL-IBM-Plex.txt"))).toBe(true);
  });

  test("uses the app's palette for both themes", () => {
    const css = readFileSync(join(out, "styles/tokens.css"), "utf8");
    expect(css).toContain("--mr-bg: #1c1c1c;");
    expect(css).toContain("--mr-accent: #e8b84a;");
    expect(css).toMatch(/\[data-theme="light"\][^}]*--mr-bg: #ffffff;/);
  });

  test("shows a dev version when there is no release tag, and the tag when there is one", () => {
    expect(pickTag("")).toBeNull();
    expect(pickTag("v0.2.0\nv0.1.0\n")).toBe("v0.2.0");
    expect(pickTag("v1.0.0-rc.1\nv0.9.1\n")).toBe("v0.9.1");
    const html = readFileSync(join(out, "index.html"), "utf8");
    expect(html).toMatch(/v\d+\.\d+\.\d+(-dev)?/);
  });

  test("has no em dash in the published wording", () => {
    for (const p of ["index.html", "docs/index.html", "404.html", ...loadDocs().map((d) => `docs/${d.slug}/index.html`)]) {
      expect(readFileSync(join(out, p), "utf8")).not.toContain("\u2014");
    }
  });

  test("has one navbar and no metadata strip on any page", () => {
    for (const p of ["index.html", "docs/index.html", "docs/webhooks/index.html", "404.html"]) {
      const html = readFileSync(join(out, p), "utf8");
      expect(html).not.toContain('class="facts"');
      expect(html.match(/<header class="site-header">/g)).toHaveLength(1);
      expect(html).toMatch(/<button[^>]*data-theme-toggle[^>]*>.*class="i i-sun".*class="i i-moon"/);
    }
  });

  test("landing shows the three stage views, the agent prompts and its own script", () => {
    const html = readFileSync(join(out, "index.html"), "utf8");
    for (const id of ["stage-t-agent", "stage-t-state", "stage-t-scenarios", "spot-t-draft", "spot-t-debug", "spot-t-reset"]) {
      const tab = html.match(new RegExp(`<button[^>]*id="${id}"[^>]*aria-controls="([^"]+)"`));
      expect(tab).not.toBeNull();
      expect(html).toContain(`id="${tab![1]}"`);
    }
    expect(html).toContain('src="assets/js/landing.js"');
    expect(existsSync(join(out, "assets/js/landing.js"))).toBe(true);
    expect(existsSync(join(out, "assets/js/workbench.js"))).toBe(false);
  });

  test("footer links only Mockrift pages, with no other tools", () => {
    for (const p of ["index.html", "docs/index.html", "docs/configuration/index.html", "404.html"]) {
      const html = readFileSync(join(out, p), "utf8");
      for (const gone of ["More tools", "waga.glennprays.com", "dbease.glennprays.com"]) expect(html).not.toContain(gone);
    }
  });

  test("landing has the share card tags, the screenshot gallery with its lightbox, and separate PostgreSQL wording", () => {
    const html = readFileSync(join(out, "index.html"), "utf8");
    for (const tag of ['property="og:image:alt"', 'name="twitter:title"', 'name="twitter:image"']) expect(html).toContain(tag);
    for (const id of ["shot-t-editor", "shot-t-traffic", "shot-t-scenarios"]) {
      const tab = html.match(new RegExp(`<button[^>]*id="${id}"[^>]*aria-controls="([^"]+)"`));
      expect(tab).not.toBeNull();
      expect(html).toContain(`id="${tab![1]}"`);
    }
    for (const shot of SHOTS) expect(html).toContain(`src="${shot}"`);
    expect(html).toMatch(/<dialog[^>]*data-lightbox/);
    expect(html).not.toContain("one Docker image");
  });

  test("configuration guide documents every .env variable, active or commented", () => {
    const html = readFileSync(join(out, "docs/configuration/index.html"), "utf8");
    const text = readFileSync(join(import.meta.dir, "../.env.example"), "utf8");
    const env = [...text.matchAll(/^(?:# )?([A-Z][A-Z0-9_]*)=/gm)].map((m) => m[1]);
    expect(env.length).toBeGreaterThanOrEqual(20);
    for (const v of [...env, "DATABASE_URL"]) expect(html).toContain(`<td><code>${v}</code></td>`);
  });

  test("published pages name no internal stack settings or retired variables", () => {
    // The postgres image's own `POSTGRES_PASSWORD:` key stays; operators never set or read it as a variable.
    const leaks = [
      "SPRING_DATASOURCE", "Spring's relaxed binding", "POSTGRES_PASSWORD=", "${POSTGRES_PASSWORD", "MOCKRIFT_MOCK_LISTENER",
      "MOCKRIFT_PUBLIC_MANAGEMENT_URL", "MOCKRIFT_PUBLIC_LISTENER_URL", "mockrift.callbacks.worker.enabled", "mockrift.simulation.worker.enabled",
    ];
    for (const p of ["index.html", "docs/index.html", ...loadDocs().map((d) => `docs/${d.slug}/index.html`)]) {
      const html = readFileSync(join(out, p), "utf8");
      for (const leak of leaks) expect(html, `${p} mentions ${leak}`).not.toContain(leak);
    }
  });
});

describe("link checker", () => {
  test("reports a missing page and a missing fragment, and accepts good links", () => {
    const dir = mkdtempSync(join(tmpdir(), "mockrift-links-"));
    try {
      mkdirSync(join(dir, "docs/a"), { recursive: true });
      writeFileSync(join(dir, "index.html"), '<a href="docs/a/">a</a><a href="docs/a/#here">h</a><a href="docs/b/">b</a><a href="#nope">n</a><a href="https://x.test/">x</a>');
      writeFileSync(join(dir, "docs/a/index.html"), '<h2 id="here">x</h2><a href="../../">home</a>');
      const broken = checkLinks(dir, ["/", "/docs/a/"]);
      expect(broken.map((b) => `${b.page} ${b.href} ${b.reason}`)).toEqual(["/ docs/b/ target missing", '/ #nope no id "nope"']);
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
});

describe("markdown", () => {
  test("gives headings unique ids and collects h2/h3 for the table of contents", () => {
    const doc = compileDoc("x", "---\ntitle: X\norder: 3\n---\n## Setup\n### Setup\n#### Deep\n");
    expect(doc.headings).toEqual([{ depth: 2, text: "Setup", id: "setup" }, { depth: 3, text: "Setup", id: "setup-2" }]);
    expect(doc.order).toBe(3);
  });

  test("refuses a page without a title", () => {
    expect(() => compileDoc("x", "# no front matter")).toThrow("front matter needs a title");
  });

  test("reads front matter values that contain colons", () => {
    expect(frontMatter("---\ndescription: a: b\n---\nbody").data.description).toBe("a: b");
  });

  test("escapes code, including inside highlighted tokens", () => {
    expect(highlight('{"a": "<b>"}', "json")).toBe('{<span class="tk-k">&quot;a&quot;</span>: <span class="tk-s">&quot;&lt;b&gt;&quot;</span>}');
    expect(highlight("<script>", "unknown")).toBe("&lt;script&gt;");
    expect(slugify("Verify the `signature`!")).toBe("verify-the-signature");
  });

  test("generates light values for every color", () => {
    const css = tokensCss({ color: { bg: { $value: "#000", $extensions: { mode: { light: "#fff" } } }, ink: { $value: "#eee" } }, font: {}, radius: {} });
    expect(css).toContain(':root[data-theme="light"] {\n  color-scheme: light;\n  --mr-bg: #fff;\n  --mr-ink: #eee;');
  });
});

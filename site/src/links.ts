import { existsSync, readFileSync, statSync } from "node:fs";
import { join, posix } from "node:path";

export type BrokenLink = { page: string; href: string; reason: string };

/** Every id="…" in a page. */
export function anchors(html: string): Set<string> {
  return new Set([...html.matchAll(/\sid="([^"]+)"/g)].map((m) => m[1]));
}

/** Maps a site URL path to the file that serves it: /docs/x/ -> docs/x/index.html. */
export function fileFor(out: string, urlPath: string): string | null {
  const clean = decodeURIComponent(urlPath).replace(/^\/+/, "");
  const direct = join(out, clean);
  if (clean === "" || urlPath.endsWith("/")) {
    const index = join(direct, "index.html");
    return existsSync(index) ? index : null;
  }
  if (existsSync(direct) && statSync(direct).isFile()) return direct;
  if (existsSync(join(direct, "index.html"))) return join(direct, "index.html");
  return null;
}

/**
 * Checks href and src attributes of every page against the built output: the target file must exist and a #fragment
 * must name an id in it. External (scheme or protocol-relative) links and mailto are not checked.
 */
export function checkLinks(out: string, pages: string[]): BrokenLink[] {
  const broken: BrokenLink[] = [];
  const cache = new Map<string, Set<string>>();
  const idsOf = (file: string) => {
    let ids = cache.get(file);
    if (!ids) {
      ids = anchors(readFileSync(file, "utf8"));
      cache.set(file, ids);
    }
    return ids;
  };
  for (const page of pages) {
    const file = fileFor(out, page);
    if (!file) {
      broken.push({ page, href: page, reason: "page not built" });
      continue;
    }
    const html = readFileSync(file, "utf8");
    for (const m of html.matchAll(/\s(?:href|src)="([^"]*)"/g)) {
      const href = m[1].replace(/&amp;/g, "&");
      if (href === "" || /^[a-z][a-z0-9+.-]*:/i.test(href) || href.startsWith("//")) continue;
      const [pathPart, fragment] = href.split("#", 2);
      const base = page.endsWith("/") ? page : posix.dirname(page) + "/";
      const target = pathPart === "" ? page : posix.normalize(pathPart.startsWith("/") ? pathPart : base + pathPart);
      const targetFile = pathPart === "" ? file : fileFor(out, target.split("?")[0]);
      if (!targetFile) {
        broken.push({ page, href, reason: "target missing" });
        continue;
      }
      if (fragment && targetFile.endsWith(".html") && !idsOf(targetFile).has(fragment)) {
        broken.push({ page, href, reason: `no id "${fragment}"` });
      }
    }
  }
  return broken;
}

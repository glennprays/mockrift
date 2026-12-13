/**
 * Rasterizes the brand SVGs in img/ into the PNG and ICO files the README, the web app and the site use, and renders
 * the Open Graph card from site/og/og-image.html. Run from site/: `bun run brand`.
 *
 * Needs a Chromium-family browser: set CHROME to its path, or have google-chrome, chromium or chromium-browser on PATH.
 * The outputs are committed; CI does not run this.
 */
import { mkdtempSync, readFileSync, writeFileSync, copyFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { pathToFileURL } from "node:url";

const root = resolve(import.meta.dir, "../..");
const img = join(root, "img");
const pub = join(root, "apps/web/public");
const siteImg = join(root, "site/assets/img");

function chrome(): string {
  if (process.env.CHROME) return process.env.CHROME;
  for (const name of ["google-chrome", "chromium", "chromium-browser", "chrome"]) {
    const found = Bun.which(name);
    if (found) return found;
  }
  throw new Error("No Chromium found. Set CHROME=/path/to/chrome.");
}

const work = mkdtempSync(join(tmpdir(), "mockrift-brand-"));

function shoot(url: string, width: number, height: number, out: string, transparent = true) {
  const args = [
    chrome(), "--headless", "--no-sandbox", "--disable-gpu", "--hide-scrollbars", "--allow-file-access-from-files",
    `--window-size=${width},${height}`, `--screenshot=${out}`,
  ];
  if (transparent) args.push("--default-background-color=00000000");
  const r = Bun.spawnSync([...args, url], { stdout: "ignore", stderr: "pipe" });
  if (r.exitCode !== 0) throw new Error(`chrome failed for ${out}: ${r.stderr.toString()}`);
}

/** Renders an SVG file into a square PNG of `size` pixels. */
function square(svg: string, size: number, out: string) {
  const page = join(work, `mark-${size}.html`);
  writeFileSync(page, `<!doctype html><html><body style="margin:0;background:transparent">` +
    `<img src="${pathToFileURL(svg).href}" width="${size}" height="${size}" style="display:block"></body></html>`);
  shoot(pathToFileURL(page).href, size, size, out);
}

/** Packs PNG images into one ICO (PNG-compressed entries, supported by every current browser and Windows Vista+). */
export function packIco(pngs: { size: number; data: Uint8Array }[]): Uint8Array {
  const header = 6, entry = 16;
  let offset = header + entry * pngs.length;
  const total = offset + pngs.reduce((n, p) => n + p.data.length, 0);
  const buf = new Uint8Array(total);
  const view = new DataView(buf.buffer);
  view.setUint16(0, 0, true); // reserved
  view.setUint16(2, 1, true); // type: icon
  view.setUint16(4, pngs.length, true);
  pngs.forEach((p, i) => {
    const at = header + entry * i;
    buf[at] = p.size >= 256 ? 0 : p.size;
    buf[at + 1] = p.size >= 256 ? 0 : p.size;
    view.setUint16(at + 4, 1, true); // color planes
    view.setUint16(at + 6, 32, true); // bits per pixel
    view.setUint32(at + 8, p.data.length, true);
    view.setUint32(at + 12, offset, true);
    buf.set(p.data, offset);
    offset += p.data.length;
  });
  return buf;
}

if (import.meta.main) {
  try {
    const mark = join(img, "mark.svg");
    square(mark, 512, join(img, "logo.png"));
    square(mark, 180, join(pub, "apple-touch-icon.png"));
    square(mark, 32, join(pub, "favicon-32x32.png"));
    square(mark, 16, join(pub, "favicon-16x16.png"));
    square(mark, 48, join(work, "48.png"));
    copyFileSync(mark, join(pub, "favicon.svg"));
    const ico = packIco([16, 32, 48].map((size) => ({
      size,
      data: new Uint8Array(readFileSync(size === 48 ? join(work, "48.png") : join(pub, `favicon-${size}x${size}.png`))),
    })));
    writeFileSync(join(pub, "favicon.ico"), ico);

    const og = join(img, "og-image.png");
    shoot(pathToFileURL(join(root, "site/og/og-image.html")).href, 1200, 630, og, false);
    copyFileSync(og, join(siteImg, "og-image.png"));
    console.log("brand assets written: img/, apps/web/public/, site/assets/img/");
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
}

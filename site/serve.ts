/** Serves ../_site on http://localhost:4000 for previewing the built site. */
import { existsSync, statSync } from "node:fs";
import { join, normalize, resolve } from "node:path";

const out = resolve(import.meta.dir, "../_site");
const port = Number(process.env.PORT ?? 4000);

Bun.serve({
  port,
  fetch(req) {
    const path = normalize(decodeURIComponent(new URL(req.url).pathname)).replace(/^(\.\.[/\\])+/, "");
    let file = join(out, path);
    if (!file.startsWith(out)) return new Response("forbidden", { status: 403 });
    if (existsSync(file) && statSync(file).isDirectory()) file = join(file, "index.html");
    if (existsSync(file)) return new Response(Bun.file(file));
    return new Response(Bun.file(join(out, "404.html")), { status: 404 });
  },
});
console.log(`serving ${out} on http://localhost:${port}`);

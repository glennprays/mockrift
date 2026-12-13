import { Marked, type Tokens } from "marked";
import { esc, highlight, slugify } from "./html";

export type Heading = { depth: number; text: string; id: string };

export type DocPage = {
  slug: string;
  title: string;
  description: string;
  order: number;
  html: string;
  headings: Heading[];
  /** Plain text for the search index. */
  text: string;
};

/** Splits `---` front matter (simple `key: value` lines) from the Markdown body. */
export function frontMatter(source: string): { data: Record<string, string>; body: string } {
  const m = /^---\n([\s\S]*?)\n---\n?/.exec(source);
  if (!m) return { data: {}, body: source };
  const data: Record<string, string> = {};
  for (const line of m[1].split("\n")) {
    const i = line.indexOf(":");
    if (i > 0) data[line.slice(0, i).trim()] = line.slice(i + 1).trim();
  }
  return { data, body: source.slice(m[0].length) };
}

export function compileDoc(slug: string, source: string): DocPage {
  const { data, body } = frontMatter(source);
  if (!data.title) throw new Error(`${slug}.md: front matter needs a title`);
  const headings: Heading[] = [];
  const used = new Set<string>();
  const marked = new Marked({
    gfm: true,
    renderer: {
      heading(this: { parser: { parseInline(t: Tokens.Generic[]): string } }, token: Tokens.Heading) {
        const inner = this.parser.parseInline(token.tokens);
        let id = slugify(token.text) || "section";
        for (let n = 2; used.has(id); n++) id = `${slugify(token.text)}-${n}`;
        used.add(id);
        if (token.depth >= 2 && token.depth <= 3) headings.push({ depth: token.depth, text: token.text.replace(/`/g, ""), id });
        return `<h${token.depth} id="${id}"><a class="anchor" href="#${id}" aria-hidden="true" tabindex="-1">#</a>${inner}</h${token.depth}>\n`;
      },
      code(token: Tokens.Code) {
        const lang = (token.lang ?? "").trim().split(/\s+/)[0];
        const label = lang ? `<span class="code-lang">${esc(lang)}</span>` : "";
        return `<div class="code">${label}<pre><code${lang ? ` class="language-${esc(lang)}"` : ""}>${highlight(token.text, lang)}</code></pre></div>\n`;
      },
      table(this: { parser: { parseInline(t: Tokens.Generic[]): string } }, token: Tokens.Table) {
        const head = `<tr>${token.header.map((c) => `<th>${this.parser.parseInline(c.tokens)}</th>`).join("")}</tr>`;
        const rows = token.rows.map((r) => `<tr>${r.map((c) => `<td>${this.parser.parseInline(c.tokens)}</td>`).join("")}</tr>`).join("");
        return `<div class="table-wrap"><table><thead>${head}</thead><tbody>${rows}</tbody></table></div>\n`;
      },
    },
  });
  const html = marked.parse(body, { async: false }) as string;
  const text = html
    .replace(/<a class="anchor"[^>]*>#<\/a>|<span class="code-lang">[^<]*<\/span>/g, "")
    .replace(/<[^>]+>/g, " ")
    .replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, "&")
    .replace(/\s+/g, " ")
    .trim();
  return {
    slug,
    title: data.title,
    description: data.description ?? "",
    order: Number(data.order ?? 99),
    html,
    headings,
    text,
  };
}

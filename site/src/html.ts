const ESCAPES: Record<string, string> = { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" };

export const esc = (s: string) => s.replace(/[&<>"']/g, (c) => ESCAPES[c]);

export function slugify(text: string): string {
  return text
    .toLowerCase()
    .replace(/<[^>]+>/g, "")
    .replace(/&[a-z]+;|&#\d+;/g, "")
    .replace(/[`'"]/g, "")
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "");
}

/**
 * Small build-time highlighter for the languages the docs use. Works on raw text and escapes every token, so the
 * output is always safe HTML.
 */
export function highlight(code: string, lang: string): string {
  const rules: [RegExp, string][] =
    lang === "json" || lang === "jsonc"
      ? [[/"(?:[^"\\]|\\.)*"(?=\s*:)/y, "k"], [/"(?:[^"\\]|\\.)*"/y, "s"], [/-?\b\d+(?:\.\d+)?\b/y, "n"], [/\b(?:true|false|null)\b/y, "n"], [/\/\/[^\n]*/y, "c"]]
      : lang === "bash" || lang === "sh" || lang === "shell"
        ? [[/#[^\n]*/y, "c"], [/'[^']*'/y, "s"], [/"(?:[^"\\]|\\.)*"/y, "s"], [/(?<=\s)--?[A-Za-z][\w-]*/y, "f"], [/\$\{?[A-Za-z_][\w]*\}?/y, "v"]]
        : lang === "yaml" || lang === "yml"
          ? [[/#[^\n]*/y, "c"], [/^[ \t-]*[\w.-]+(?=:)/my, "k"], [/'[^']*'|"(?:[^"\\]|\\.)*"/y, "s"], [/\$\{[^}]*\}/y, "v"]]
          : lang === "http"
            ? [[/^(?:GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)\b/my, "k"], [/^[A-Za-z-]+(?=:)/my, "f"], [/HTTP\/\d(?:\.\d)? \d{3}/y, "n"]]
            : [];
  if (!rules.length) return esc(code);
  let out = "";
  let plain = "";
  let i = 0;
  outer: while (i < code.length) {
    for (const [re, cls] of rules) {
      re.lastIndex = i;
      const m = re.exec(code);
      if (m && m.index === i && m[0].length > 0) {
        out += esc(plain) + `<span class="tk-${cls}">${esc(m[0])}</span>`;
        plain = "";
        i += m[0].length;
        continue outer;
      }
    }
    plain += code[i++];
  }
  return out + esc(plain);
}

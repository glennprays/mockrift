import type { Json } from "./v2";

export type ParsedCurl = { method: string; path: string; headers: Record<string, string>; body: Json | string | null };

/** Splits a shell-ish command line into words, honoring single and double quotes and backslash line breaks. */
export function shellWords(input: string): string[] {
  const words: string[] = [];
  let cur = "";
  let quote: '"' | "'" | null = null;
  let has = false;
  const text = input.replace(/\\\r?\n/g, " ");
  for (let i = 0; i < text.length; i++) {
    const c = text[i]!;
    if (quote) {
      if (c === quote) quote = null;
      else if (c === "\\" && quote === '"' && i + 1 < text.length) cur += text[++i];
      else cur += c;
    } else if (c === '"' || c === "'") {
      quote = c;
      has = true;
    } else if (/\s/.test(c)) {
      if (has || cur) words.push(cur);
      cur = "";
      has = false;
    } else if (c === "\\" && i + 1 < text.length) {
      cur += text[++i];
      has = true;
    } else {
      cur += c;
      has = true;
    }
  }
  if (has || cur) words.push(cur);
  return words;
}

/** Parses a pasted cURL command into method, path (relative to the mock host when it matches), headers and body. */
export function parseCurl(input: string, mockBase?: string): ParsedCurl | null {
  const words = shellWords(input.trim());
  if (words[0] !== "curl") return null;
  let method: string | null = null;
  let target: string | null = null;
  let data: string | null = null;
  const headers: Record<string, string> = {};
  for (let i = 1; i < words.length; i++) {
    const w = words[i]!;
    if (w === "-X" || w === "--request") method = (words[++i] ?? "").toUpperCase();
    else if (w.startsWith("-X") && w.length > 2) method = w.slice(2).toUpperCase();
    else if (w === "-H" || w === "--header") {
      const h = words[++i] ?? "";
      const at = h.indexOf(":");
      if (at > 0) headers[h.slice(0, at).trim()] = h.slice(at + 1).trim();
    } else if (["-d", "--data", "--data-raw", "--data-binary", "--data-ascii"].includes(w)) data = words[++i] ?? "";
    else if (w === "--url") target = words[++i] ?? null;
    else if (w === "-u" || w === "--user") {
      i++; // credentials are never kept
    } else if (w.startsWith("-")) {
      if (["-o", "--output", "-A", "--user-agent", "-e", "--referer", "-b", "--cookie", "-m", "--max-time"].includes(w)) i++;
    } else if (target === null) target = w;
  }
  if (target === null) return null;
  let path = target;
  try {
    const u = new URL(target);
    path = u.pathname + u.search;
    if (mockBase) {
      const base = new URL(mockBase);
      if (u.origin === base.origin && u.pathname.startsWith(base.pathname.replace(/\/$/, "") + "/")) {
        path = u.pathname.slice(base.pathname.replace(/\/$/, "").length) + u.search;
      }
    }
  } catch {
    /* already a path */
  }
  const lower = Object.fromEntries(Object.entries(headers).map(([k, v]) => [k.toLowerCase(), v]));
  const kept: Record<string, string> = {};
  for (const [k, v] of Object.entries(headers)) {
    if (!["authorization", "cookie", "proxy-authorization", "content-length", "host"].includes(k.toLowerCase())) kept[k] = v;
  }
  let body: Json | string | null = null;
  if (data !== null) {
    try {
      body = JSON.parse(data) as Json;
    } catch {
      body = data;
    }
  }
  void lower;
  return { method: method ?? (data !== null ? "POST" : "GET"), path, headers: kept, body };
}

import type { Json } from "@/lib/v2";

/** The text a body editor shows for a stored body value. */
export function bodyToText(body: Json): string {
  if (body === null || body === undefined) return "";
  return typeof body === "string" ? body : JSON.stringify(body, null, 2);
}

/**
 * The stored value for the text a person typed: a JSON object or array when the text parses as one (so the saved
 * mock holds a JSON value, never a string the client must encode), otherwise the text itself, empty meaning no body.
 */
export function textToBody(text: string): Json {
  if (text.trim() === "") return null;
  const t = text.trim();
  if (t.startsWith("{") || t.startsWith("[")) {
    try {
      const parsed = JSON.parse(t) as Json;
      if (typeof parsed === "object") return parsed;
    } catch {
      /* still typing: keep the text */
    }
  }
  return text;
}

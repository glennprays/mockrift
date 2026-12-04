/**
 * Durations are typed as "10 s" or "2 min", never milliseconds. The API keeps milliseconds; these helpers are the
 * only translation layer (UI adapter, schema untouched).
 */

export type Unit = "ms" | "s" | "min";

const UNIT_MS: Record<Unit, number> = { ms: 1, s: 1000, min: 60_000 };

/** Parses "10 s", "2min", "1.5 s", "250 ms", or a bare number (seconds). Returns null when it is not a duration. */
export function parseDuration(text: string): number | null {
  const m = /^\s*(\d+(?:[.,]\d+)?)\s*(ms|s|sec|secs|seconds?|m|min|mins|minutes?)?\s*$/i.exec(text);
  if (!m) return null;
  const value = Number(m[1]!.replace(",", "."));
  const raw = (m[2] ?? "s").toLowerCase();
  const unit: Unit = raw === "ms" ? "ms" : raw.startsWith("m") ? "min" : "s";
  const ms = Math.round(value * UNIT_MS[unit]);
  return Number.isFinite(ms) ? ms : null;
}

/** Shortest exact text: 0 -> "0 s", 120 -> "120 ms", 10000 -> "10 s", 90000 -> "90 s", 120000 -> "2 min". */
export function formatDuration(ms: number): string {
  if (ms === 0) return "0 s";
  if (ms % 60_000 === 0) return `${ms / 60_000} min`;
  if (ms % 1000 === 0) return `${ms / 1000} s`;
  return `${ms} ms`;
}

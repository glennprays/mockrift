import type { Sandbox } from "./api";

/** Text shown for a mock's state in the tree, tab strip and status bar. One question: is it live. */
export function mockStatus(s: Pick<Sandbox, "status" | "liveRevision" | "draftRevision">): string {
  if (s.status === "ARCHIVED") return "Archived";
  if (s.liveRevision != null) return `Live, rev ${s.liveRevision}`;
  if (s.draftRevision != null) return "Draft only";
  return "Not published";
}

export function isLive(s: Pick<Sandbox, "status" | "liveRevision">): boolean {
  return s.status === "ACTIVE" && s.liveRevision != null;
}

/** HH:MM:SS in the viewer's zone, for traffic and activity rows. */
export function clock(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleTimeString("en-GB", { hour12: false });
}

/** "12 Nov" style date plus time for rows older than today. */
export function when(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  const today = new Date();
  return d.toDateString() === today.toDateString()
    ? clock(iso)
    : `${d.toLocaleDateString("en-GB", { day: "numeric", month: "short" })} ${clock(iso)}`;
}

export function methodShort(method: string): string {
  return method === "DELETE" ? "DEL" : method;
}

export function methodClass(method: string): string {
  switch (method) {
    case "GET":
      return "text-get";
    case "DELETE":
      return "text-del";
    case "POST":
    case "PUT":
    case "PATCH":
      return "text-post";
    default:
      return "text-muted";
  }
}

export function statusClass(status: number): string {
  return status >= 400 ? "text-del" : "text-get";
}

/** Slug preview from a name: lower case, dashes, at most 63 characters. */
export function slugify(name: string): string {
  return name
    .normalize("NFKD")
    .replace(/[\u0300-\u036f]/g, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 63)
    .replace(/-+$/g, "");
}

/** Display text for any thrown value: API error, network failure or native error. */
export function errorText(err: unknown): string {
  const e = err as { message?: unknown } | null;
  if (e && typeof e === "object" && typeof e.message === "string" && e.message.length > 0) return e.message;
  return err instanceof TypeError ? "Could not reach the server" : "Request failed";
}

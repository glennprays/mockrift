import type { Definition } from "./api";

/**
 * Unsaved draft edits kept in sessionStorage so a session expiry or lost connection never costs work.
 * Keyed by mock and revision, holds the definition only (never credentials), dropped on a successful save.
 */
const PREFIX = "mockrift.localDraft:";

type Stored = { definition: Definition; baseChecksum: string | null; savedAt: number };

function key(mockId: string, revision: number): string {
  return `${PREFIX}${mockId}:${revision}`;
}

export function stashDraft(mockId: string, revision: number, definition: Definition, baseChecksum: string | null): void {
  try {
    sessionStorage.setItem(key(mockId, revision), JSON.stringify({ definition, baseChecksum, savedAt: Date.now() } satisfies Stored));
  } catch {
    /* quota or private mode: the edit stays in memory only */
  }
}

export function recoverDraft(mockId: string, revision: number): Stored | null {
  try {
    const raw = sessionStorage.getItem(key(mockId, revision));
    return raw ? (JSON.parse(raw) as Stored) : null;
  } catch {
    return null;
  }
}

export function dropDraft(mockId: string, revision: number): void {
  try {
    sessionStorage.removeItem(key(mockId, revision));
  } catch {
    /* nothing to drop */
  }
}

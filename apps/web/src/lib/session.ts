/**
 * Browser session state shared by the API client and the UI. The session id lives only in an HttpOnly cookie
 * the page cannot read; the CSRF token is kept in memory (never in storage) and re-issued by GET /session.
 */

type Listener = () => void;

let csrfToken: string | null = null;
const expiredListeners = new Set<Listener>();

export function setCsrfToken(token: string | null): void {
  csrfToken = token;
}

export function getCsrfToken(): string | null {
  return csrfToken;
}

/** Called by the API client when a management call answers 401 while a session was believed to be live. */
export function onSessionExpired(listener: Listener): () => void {
  expiredListeners.add(listener);
  return () => {
    expiredListeners.delete(listener);
  };
}

export function notifySessionExpired(): void {
  csrfToken = null;
  expiredListeners.forEach((l) => l());
}

/** The display name is a label remembered between visits; it is not a credential. */
const NAME_KEY = "mockrift.displayName";

export function rememberedName(): string {
  try {
    return localStorage.getItem(NAME_KEY) ?? "";
  } catch {
    return "";
  }
}

export function rememberName(name: string): void {
  try {
    localStorage.setItem(NAME_KEY, name);
  } catch {
    /* storage unavailable: the name is simply not remembered */
  }
}

export const dismissedRecommendationsKey = 'autark-os:dismissed-recommendations';
const STORAGE_KEY = 'autark-os-admin-token';
export const ADMIN_SESSION_EXPIRED_EVENT = 'autark-os-admin-session-expired';
export type AdminSessionEndReason = 'expired' | 'logout';

type TokenStorage = Pick<Storage, 'removeItem'>;
let expirationNotified = false;
let requests = new AbortController();

export function sessionSignal(signal?: AbortSignal | null) {
  return signal ? AbortSignal.any([requests.signal, signal]) : requests.signal;
}

// Extensions use native fetch. Apply the same lifetime and denial handling as the API client.
export async function sessionFetch(url: string, init: RequestInit): Promise<Response> {
  const signal = sessionSignal(init.signal);
  signal.throwIfAborted();
  const response = await fetch(url, { ...init, signal });
  signal.throwIfAborted();
  if (response.status === 401) notifyAdminSessionExpired();
  return response;
}

const sessionChannel = typeof window !== 'undefined' && typeof BroadcastChannel !== 'undefined'
  ? new BroadcastChannel('autark-os-admin-session') : null;

if (sessionChannel) {
  sessionChannel.onmessage = ({ data }: MessageEvent<unknown>) => {
    if (data === 'signed-in' && !expirationNotified) {
      endSession('expired', false);
      window.location.reload();
    }
    if (data === 'logout' || data === 'expired') endSession(data, false);
  };
}

export function adminSessionEnded() { return expirationNotified; }

export function clearLegacyAdminToken(storage: TokenStorage | undefined = globalThis.localStorage) {
  try {
    storage?.removeItem(STORAGE_KEY);
  } catch {
    // A blocked storage API must not prevent cookie-based authentication.
  }
}

export function markAdminSessionActive(newLogin = false) {
  if (requests.signal.aborted) requests = new AbortController();
  if (newLogin) sessionChannel?.postMessage('signed-in');
  expirationNotified = false;
}

export function notifyAdminSessionExpired() {
  endSession('expired');
}

export function notifyAdminLogout() {
  endSession('logout');
}

function endSession(reason: AdminSessionEndReason, broadcast = true) {
  if (expirationNotified && reason !== 'logout') {
    return;
  }
  expirationNotified = true;
  requests.abort();
  try { globalThis.localStorage?.removeItem(dismissedRecommendationsKey); } catch { /* Storage may be disabled. */ }
  globalThis.dispatchEvent?.(new CustomEvent<AdminSessionEndReason>(ADMIN_SESSION_EXPIRED_EVENT, { detail: reason }));
  if (broadcast) sessionChannel?.postMessage(reason);
}

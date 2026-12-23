import assert from 'node:assert/strict';
import { afterEach, test, vi } from 'vitest';
import { ADMIN_SESSION_EXPIRED_EVENT, clearLegacyAdminToken, markAdminSessionActive, notifyAdminSessionExpired, sessionFetch } from '../adminSecuritySession';

function memoryStorage() {
  const values = new Map();
  return {
    values,
    setItem: (key, value) => values.set(key, value),
    removeItem: (key) => values.delete(key),
  };
}

afterEach(() => { vi.unstubAllGlobals(); markAdminSessionActive(); });

test('removes the legacy plaintext browser token', () => {
  const storage = memoryStorage();
  storage.setItem('autark-os-admin-token', 'abc123');

  clearLegacyAdminToken(storage);
  assert.equal(storage.values.has('autark-os-admin-token'), false);
});

test('emits only one expired-session event for a burst of unauthorized requests', () => {
  let eventCount = 0;
  const previousDispatch = globalThis.dispatchEvent;
  Object.defineProperty(globalThis, 'dispatchEvent', {
    configurable: true,
    value: (event: Event) => {
      if (event.type === ADMIN_SESSION_EXPIRED_EVENT) eventCount += 1;
      return true;
    },
  });

  notifyAdminSessionExpired();
  notifyAdminSessionExpired();
  assert.equal(eventCount, 1);

  Object.defineProperty(globalThis, 'dispatchEvent', { configurable: true, value: previousDispatch });
});

test('a response from an old session cannot complete in the next one, even with a caller signal', async () => {
  let finish!: (response: Response) => void;
  const deferred = new Promise<Response>(resolve => { finish = resolve; });
  const request = vi.fn().mockReturnValue(deferred);
  vi.stubGlobal('fetch', request);
  const caller = new AbortController();
  const result = sessionFetch('/api/example', { signal: caller.signal });
  notifyAdminSessionExpired();
  assert.equal(request.mock.calls[0][1].signal.aborted, true);
  assert.equal(caller.signal.aborted, false);
  markAdminSessionActive();
  finish(new Response('old result'));
  await assert.rejects(result, { name: 'AbortError' });
  assert.equal((await sessionFetch('/api/example', {})).status, 200);
});

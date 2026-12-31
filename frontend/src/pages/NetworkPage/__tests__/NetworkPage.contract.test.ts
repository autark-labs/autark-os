import { expect, test } from 'vitest';
import { projectZone, type ProjectView } from '@/types/compose';

test('access columns reflect the saved audience, even when the app is stopped or the private link is down', () => {
  const local = { port: 8080, address: '127.0.0.1', status: 'Stopped' } as ProjectView;
  expect(projectZone(local)).toBe('server');
  expect(projectZone({ ...local, address: '192.168.0.7' })).toBe('lan');
  expect(projectZone({ ...local, privateAccess: true, privateUrl: null })).toBe('private');
  expect(projectZone({ ...local, port: 0 })).toBeNull();
});

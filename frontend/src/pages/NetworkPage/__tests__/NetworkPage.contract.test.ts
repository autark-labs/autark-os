import { expect, test } from 'vitest';
import { projectZone, type ProjectView } from '@/types/compose';

test('the saved audience survives service stops and private link outages', () => {
  const local = { audience: 'server', port: 8080, address: '127.0.0.1', status: 'Stopped' } as ProjectView;
  expect(projectZone(local)).toBe('server');
  expect(projectZone({ ...local, audience: 'lan' })).toBe('lan');
  expect(projectZone({ ...local, audience: 'private', privateUrl: null })).toBe('private');
  expect(projectZone({ ...local, audience: 'both', privateUrl: null })).toBe('both');
  expect(projectZone({ ...local, audience: 'none', port: 0 })).toBeNull();
});

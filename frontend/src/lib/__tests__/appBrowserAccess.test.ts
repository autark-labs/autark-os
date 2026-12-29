import { describe, it, expect } from 'vitest';
import { appBrowserAccessReason, privateConnection, serverOnlyAccessReason } from '../appBrowserAccess';

describe('application browser access', () => {
  it('prevents another device from opening its own loopback address', () => {
    for (const url of ['http://localhost:18384', 'http://127.0.0.1:18384', 'http://[::1]:18384']) {
      expect(appBrowserAccessReason(url, '192.168.1.50')).toBe(serverOnlyAccessReason);
    }
  });
  it('allows server-local browsers, LAN addresses, and verified private links', () => {
    expect(appBrowserAccessReason('http://localhost:18384', 'localhost')).toBeNull();
    expect(appBrowserAccessReason('http://192.168.1.50:18384', '192.168.1.50')).toBeNull();
    expect(appBrowserAccessReason('https://server.example.ts.net:18384', 'server.example.ts.net')).toBeNull();
    expect(appBrowserAccessReason('/apps', '192.168.1.50')).toBeNull();
  });
});

it('only builds a loopback tunnel from a parsed private HTTP endpoint', () => {
  const connection = privateConnection('http://localhost:23456/ui?token=secret#fragment', 'server.example');
  expect(connection?.command).toBe('ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:8090:127.0.0.1:23456 user@server');
  expect(connection?.address).toBe('http://127.0.0.1:8090/ui');
  expect(privateConnection('https://[::1]', 'server.example')?.command).toContain('[::1]:443');
  expect(privateConnection('https://127.example.com', 'server.example')).toBeNull();
  expect(privateConnection('http://localhost:1234', 'localhost')).toBeNull();
});

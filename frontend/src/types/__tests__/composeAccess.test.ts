import { expect, it } from 'vitest';
import { projectAudience, projectLinks, type ProjectView } from '../compose';

const localUrl = 'http://127.0.0.1:18080';
const route = {
  localUrl, primaryOpenUrl: localUrl, privateUrl: null, privateLinkStatus: 'not_enabled',
  localPort: 18080, privatePort: null, backendTargetUrl: localUrl, backendProtocol: 'http',
};
const project: ProjectView = {
  name: 'Test', id: 'project-test', status: 'Running', address: '127.0.0.1', port: 18080,
  services: ['web'], volumes: [], images: [], audience: 'server', accessRoute: route,
};

it('opens loopback only on the host and uses the server-provided LAN link even through a different dashboard name', () => {
  expect(projectLinks(project, 'localhost').open).toBe(localUrl);
  expect(projectLinks(project, 'remote.example')).toMatchObject({ open: null, openLocal: null, local: localUrl });
  const lanUrl = 'http://box.lan:18080';
  const lan: ProjectView = { ...project, audience: 'lan', address: '192.168.1.22',
    accessRoute: { ...route, localUrl: lanUrl, primaryOpenUrl: lanUrl } };
  expect(projectAudience(lan)).toBe('Home network');
  expect(projectLinks(lan, 'remote.example').open).toBe(lanUrl);
  expect(projectLinks({ ...lan, accessRoute: null }, lan.address).open).toBeNull();
});

it('never constructs a fallback URL for a private, unverified, or stopped project', () => {
  const privateUrl = 'https://server.example.ts.net:443';
  const app: ProjectView = { ...project, audience: 'private', accessRoute: {
    ...route, privateUrl, privateLinkStatus: 'verified', primaryOpenUrl: privateUrl,
  } };
  expect(projectAudience(app)).toBe('Tailscale');
  expect(projectLinks(app, 'remote.example')).toEqual({ open: privateUrl, local: null, openLocal: null, privateUrl });
  expect(projectLinks({ ...app, status: 'Stopped' }, 'localhost').open).toBeNull();
  expect(projectLinks({ ...app, accessRoute: { ...route, privateUrl, privateLinkStatus: 'missing' } }, 'localhost').open).toBeNull();
  expect(projectLinks({ ...app, accessRoute: null, privateUrl }, 'localhost').open).toBeNull();
});

it('dual access prefers the verified private link and leaves LAN as an explicit choice on private failure', () => {
  const privateUrl = 'https://test.example.ts.net:18080';
  const lan = 'http://192.168.1.22:18080';
  const dual: ProjectView = { ...project, audience: 'both', accessRoute: {
    ...route, privateUrl, privateLinkStatus: 'verified', primaryOpenUrl: privateUrl, localUrl: lan,
  } };
  expect(projectLinks(dual)).toEqual({ open: privateUrl, local: lan, privateUrl, openLocal: lan });
  const offline = { ...dual, accessIssue: 'Check Tailscale', accessRoute: {
    ...route, localUrl: lan, primaryOpenUrl: null, privateLinkStatus: 'missing',
  } };
  expect(projectLinks(offline)).toEqual({ open: null, privateUrl: null, local: lan, openLocal: lan });
});

import { expect, it } from 'vitest';
import { projectAudience, projectUrl } from '../compose';

const project = {
  name: 'Test',
  id: 'project-test',
  status: 'Running',
  address: '127.0.0.1',
  port: 18080,
  services: ['web'],
  volumes: [],
  images: [],
};

it('distinguishes a usable local link from a server-only app seen over a proxy', () => {
  expect(projectUrl(project, 'localhost')).toBe('http://127.0.0.1:18080');
  expect(projectUrl(project, 'remote.example')).toBeNull();
  const lan = { ...project, address: '192.168.1.22' };
  expect(projectAudience(lan)).toBe('Home network');
  expect(projectUrl(lan, lan.address)).toBe('http://192.168.1.22:18080');
  expect(projectUrl(lan, 'remote.example')).toBeNull();
  expect(projectUrl({ ...lan, accessIssue: 'Address changed' }, lan.address)).toBeNull();
});

it('never falls back to HTTP for a private project or opens a stopped service', () => {
  const app = { ...project, privateAccess: true, privateUrl: 'https://server.example.ts.net:18080' };
  expect(projectAudience(app)).toBe('Tailscale');
  expect(projectUrl(app, 'remote.example')).toBe(app.privateUrl);
  expect(projectUrl({ ...app, status: 'Stopped' }, 'localhost')).toBeNull();
  expect(projectUrl({ ...app, privateUrl: null }, 'localhost')).toBeNull();
  expect(projectUrl({ ...app, port: 0 }, 'localhost')).toBeNull();
});

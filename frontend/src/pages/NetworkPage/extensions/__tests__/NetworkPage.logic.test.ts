import assert from 'node:assert/strict';
import { test } from 'vitest';
import type { NetworkDiagnosticsReport, PrivateAccessReconciliationReport } from '@/types/network';
import { buildNetworkIssues } from '../NetworkPage.logic';

test('waiting private-app evidence stays visible once when DNS or HTTPS is unavailable', () => {
  const issues = buildNetworkIssues({
    checks: [{ id: 'private-apps', status: 'warning', message: 'Private apps waiting' }],
    appChecks: [{ id: 'serve-vaultwarden', status: 'neutral', message: 'HTTPS unavailable' }],
  } as NetworkDiagnosticsReport, {
    apps: [{ appId: 'vaultwarden', appName: 'Vaultwarden', status: 'waiting', message: 'HTTPS unavailable', actionLabel: 'Connect this server' }],
    staleMappings: [{ id: 'unassigned', servePort: 8443 }],
  } as PrivateAccessReconciliationReport);
  assert.equal(issues.length, 2);
  assert.equal(issues[0].appId, 'vaultwarden');
  assert.equal(issues[0].message, 'HTTPS unavailable');
  assert.equal(issues[0].actionLabel, 'Connect this server');
  assert.equal(issues[1].label, 'Unassigned link on port 8443');
});

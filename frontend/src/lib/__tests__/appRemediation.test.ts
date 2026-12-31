import assert from 'node:assert/strict';
import { test } from 'vitest';
import { buildAppRemediationFromIssue } from '../appRemediation';

test('recommends a restart for an unhealthy app', () => {
  const remediation = buildAppRemediationFromIssue({
    appId: 'project-1', appName: 'Photos', status: 'unhealthy', message: 'Health check failed',
    detail: '', suggestedAction: '', repairAvailable: true, checkedAt: '2026-06-20T12:00:00Z',
  });
  assert.equal(remediation.cause, 'app-health');
  assert.equal(remediation.safeAction.action, 'restart');
});

test('normalizes reliability issues into the same private-link model for Overview and Monitoring', () => {
  const remediation = buildAppRemediationFromIssue({
    appId: 'jellyfin',
    appName: 'Jellyfin',
    status: 'missing',
    message: 'Private link is missing.',
    detail: 'No Tailscale Serve route was found.',
    suggestedAction: 'Repair private app links from Access.',
    repairAvailable: true,
    checkedAt: '2026-06-20T12:00:00Z',
  });

  assert.equal(remediation.cause, 'private-access');
  assert.equal(remediation.safeAction.to, '/access');
  assert.equal(remediation.title, 'Private access needs repair');
});

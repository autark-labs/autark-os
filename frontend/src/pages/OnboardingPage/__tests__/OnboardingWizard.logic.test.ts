import assert from 'node:assert/strict';
import { test } from 'vitest';
import { cleanPrivateAccessChoice, completedOnboardingSteps, validateServer } from '../OnboardingWizard.logic';

const draft = {
  automaticBackups: true,
  backupDestination: '/mnt/backups/autark-os',
  backupPosture: 'routine' as const,
  deviceName: 'Homelab',
  privateAccessChoice: 'local-only' as const,
  selectedApps: ['vaultwarden'],
};

test('records only actual Tailscale connections after server review', () => {
  assert.deepEqual(completedOnboardingSteps(false), ['device', 'doctor', 'storage', 'backups', 'apps']);
  assert.deepEqual(completedOnboardingSteps(true), ['device', 'doctor', 'tailscale', 'storage', 'backups', 'apps']);
});

test('requires a device name and a safe external backup path before advancing', () => {
  assert.equal(validateServer({ ...draft, deviceName: '  ' }), 'Give this device a name before continuing.');
  assert.equal(validateServer({ ...draft, backupPosture: 'external', backupDestination: 'relative/path' }), 'Backup destination must be an absolute path that starts with /.');
  assert.equal(validateServer({ ...draft, backupPosture: 'external', backupDestination: '/mnt/backups/autark-os' }), null);
});

test('uses a truthful private-access default when the saved choice is invalid', () => {
  assert.equal(cleanPrivateAccessChoice('unknown', false), 'local-only');
  assert.equal(cleanPrivateAccessChoice('unknown', true), 'already-connected');
});

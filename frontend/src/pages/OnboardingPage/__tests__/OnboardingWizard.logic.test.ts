import assert from 'node:assert/strict';
import { test } from 'vitest';
import { cleanPrivateAccessChoice, completedOnboardingSteps, validateServer } from '../OnboardingWizard.logic';

const draft = {
  deviceName: 'Homelab',
  privateAccessChoice: 'local-only' as const,
};

test('records only actual Tailscale connections after server review', () => {
  assert.deepEqual(completedOnboardingSteps(false), ['device', 'doctor', 'storage', 'backups', 'apps']);
  assert.deepEqual(completedOnboardingSteps(true), ['device', 'doctor', 'tailscale', 'storage', 'backups', 'apps']);
});

test('requires only a device name before advancing', () => {
  assert.equal(validateServer({ ...draft, deviceName: '  ' }), 'Give this device a name before continuing.');
  assert.equal(validateServer(draft), null);
});

test('uses a truthful private-access default when the saved choice is invalid', () => {
  assert.equal(cleanPrivateAccessChoice('unknown', false), 'local-only');
  assert.equal(cleanPrivateAccessChoice('unknown', true), 'already-connected');
});

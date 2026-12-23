import assert from 'node:assert/strict';
import { test } from 'vitest';
import { buildDiscoverInstallRequest } from '../DiscoverAPIClient.logic';

test('buildDiscoverInstallRequest sends duplicate acknowledgement only when explicitly approved', () => {
  const answers = { hostPort: 8080 };

  const planId = 'review-id';
  assert.deepEqual(buildDiscoverInstallRequest(answers, { planId }), { answers, planId });
  assert.deepEqual(buildDiscoverInstallRequest(answers, { planId, duplicateAcknowledged: true }),
    { answers, planId, duplicateAcknowledged: true });
});

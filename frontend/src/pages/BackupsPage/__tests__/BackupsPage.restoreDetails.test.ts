import assert from 'node:assert/strict';
import { test } from 'vitest';
import { restorePointDetails } from '../BackupsPage.restoreDetails';

test('summarizes full restore points with included app names and checksum', () => {
  const details = restorePointDetails({
    id: 1,
    appId: 'full',
    appName: 'Full backup',
    scope: 'full',
    includedAppIds: 'vaultwarden,jellyfin',
    verificationStatus: 'verified',
    restoreConfidence: 'high',
    checksumSha256: 'abc123',
    path: '/var/lib/autark-os/backups/1.zip',
  }, [
    { appId: 'vaultwarden', appName: 'Vaultwarden' },
    { appId: 'jellyfin', appName: 'Jellyfin' },
  ]);

  assert.deepEqual(details.includedApps, ['Vaultwarden', 'Jellyfin']);
  assert.equal(details.checksum, 'abc123');
  assert.match(details.verification, /Verified/);
});

test('a past verification cannot hide that its drive is unavailable', () => {
  const details = restorePointDetails({
    id: 3, appName: 'Notes', scope: 'app', includedAppIds: 'notes', verificationStatus: 'verified',
    snapshot: { destinationId: 'uuid:one', includedFolders: { notes: ['data'] }, exclusions: ['Later changes'] },
  }, [{
    appId: 'notes', appName: 'Notes', message: 'Reconnect the original drive.',
    protection: { state: 'backup_unknown', restorePointId: 3 },
  }]);
  assert.deepEqual(details.folders, ['Notes — data']);
  assert.deepEqual(details.exclusions, ['Later changes']);
  assert.ok(details.warnings.includes('Notes — Reconnect the original drive.'));
});

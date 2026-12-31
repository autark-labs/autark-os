import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { test } from 'vitest';

const root = process.cwd();

function source(relativePath) {
  return readFileSync(resolve(root, relativePath), 'utf8');
}

test('frontend recovery flows do not use legacy ownership or host inventory clients', () => {
  assert.equal(existsSync(resolve(root, 'src/api/AppOwnershipAPIClient.ts')), false);
  assert.equal(existsSync(resolve(root, 'src/api/HostInventoryAPIClient.ts')), false);
  assert.equal(existsSync(resolve(root, 'src/api/ObservedServicesAPIClient.ts')), false);
  assert.equal(existsSync(resolve(root, 'src/components/autark-os/FoundResourcesBanner.tsx')), false);
  assert.equal(existsSync(resolve(root, 'src/types/host.ts')), false);
  assert.equal(existsSync(resolve(root, '../backend/src/main/java/com/autarkos/marketplace/api/AppInstancesController.java')), false);

  const discoverTypes = source('src/types/compose.ts');
  const applicationStateLogic = source('src/repositories/applicationStateRepository.logic.ts');
  const backups = source('src/api/BackupAPIClient.ts');
  const compose = source('src/api/DiscoverAPIClient.ts');
  const recoveryDialog = source('src/pages/ApplicationsPage/ApplicationsPage.tsx');
  const installedAppsClient = source('src/api/InstalledAppsAPIClient.ts');
  const appTypes = source('src/types/app.ts');

  assert.equal(existsSync(resolve(root, 'src/types/appOwnership.ts')), false);
  assert.doesNotMatch(discoverTypes, /foundResource|HostInventoryResource/);
  assert.doesNotMatch(applicationStateLogic, /foundResource/);
  assert.equal(existsSync(resolve(root, 'src/api/AppRecoveryAPIClient.ts')), false);
  assert.equal(existsSync(resolve(root, 'src/types/appRecovery.ts')), false);
  assert.match(backups, /restoreSet/);
  assert.match(backups, /path \+ '\/restore'/);
  assert.match(compose, /discover\/projects/);
  assert.match(compose, /runProject/);
  assert.doesNotMatch(installedAppsClient, /httpClient\.(post|put|delete)|uninstallPlan/);
  assert.doesNotMatch(recoveryDialog, /ownershipTransferRequired|transferAcknowledged|Transfer management/);
  assert.doesNotMatch(recoveryDialog, /adopt|adoption/i);
  assert.doesNotMatch(recoveryDialog, /evidence\?\.source\s*\|\|/);
  assert.doesNotMatch(installedAppsClient, /listApps\(|listAppInstances|\/api\/app-instances|accessChecks\(|async telemetry\(|healthSnapshots\(|appHealthSnapshot\(|repairPrivateAccess\(/);
  assert.doesNotMatch(appTypes, /export type AppInstanceView/);
});

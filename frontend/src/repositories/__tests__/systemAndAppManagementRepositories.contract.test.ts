import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { test } from 'vitest';

const root = process.cwd();

function source(relativePath) {
  return readFileSync(resolve(root, relativePath), 'utf8');
}

test('shell doctor status uses a shared system repository query', () => {
  assert.equal(existsSync(resolve(root, 'src/repositories/systemRepository.ts')), true);
  const header = source('src/layout/SystemStatusHeader.tsx');
  const settingsController = source('src/pages/SettingsPage/useSettingsPageController.ts');
  const discoverRepository = source('src/repositories/discoverRepository.ts');
  const systemRepository = source('src/repositories/systemRepository.ts');

  assert.doesNotMatch(header, /SystemAPIClient|setInterval|clearInterval|useEffect/);
  assert.match(header, /useSystemDoctorQuery/);
  assert.match(settingsController, /useSystemDoctorQuery/);
  assert.doesNotMatch(discoverRepository, /useSystemDoctorQuery/);
  assert.match(systemRepository, /systemQueryKeys/);
  assert.match(systemRepository, /doctor:\s*\['system', 'doctor'\]/);
  assert.match(systemRepository, /useSystemDoctorQuery/);
  assert.match(systemRepository, /SystemAPIClient\.doctor/);
  assert.match(systemRepository, /refetchInterval:\s*15_000/);
});

test('My Apps uses shared inventory and job polling', () => {
  const page = source('src/pages/ApplicationsPage/ApplicationsPage.tsx');
  assert.match(page, /useApplicationStateRepository/);
  assert.match(page, /useAutarkOsJobsQuery/);
  assert.doesNotMatch(page, /setInterval|clearInterval/);
});

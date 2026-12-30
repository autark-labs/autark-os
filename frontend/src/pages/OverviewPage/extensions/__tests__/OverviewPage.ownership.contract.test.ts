import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { test } from 'vitest';

const root = resolve(import.meta.dirname, '../../../../');

function source(relativePath: string) {
  return readFileSync(resolve(root, relativePath), 'utf8');
}

test('Home and My Apps show the same owned projects, with older resources kept separate', () => {
  const home = source('pages/OverviewPage/OverviewPage.tsx');
  const applications = source('pages/ApplicationsPage/ApplicationsPage.tsx');
  const repository = source('repositories/applicationStateRepository.ts');

  assert.match(repository, /applications: applications\(state\)/);
  assert.doesNotMatch(repository, /pinnedExternalServices/);
  assert.doesNotMatch(home, /foundServices|observedServices|pinnedExternalServices|Pinned services/);
  assert.match(home, /appState\.applicationState\?\.projects/);
  assert.match(applications, /state\.applicationState\?\.projects/);
  assert.match(applications, /Found on this server/);
});

import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { test } from 'vitest';

const root = resolve(import.meta.dirname, '../../../../');

function source(relativePath: string) {
  return readFileSync(resolve(root, relativePath), 'utf8');
}

test('Home shows storage, access and backup metrics with working routes', () => {
  const cards = source('pages/OverviewPage/components/HomeDashboardPanels.tsx');
  for (const route of ['/storage', '/access', '/backups']) assert.ok(cards.includes("to: '" + route + "'"));
  assert.match(cards, /<Link key=\{to\} to=\{to\}/);
});

test('global activity keeps canonical recommendations separate from dismissible results', () => {
  const page = source('pages/OverviewPage/OverviewPage.tsx');
  const notificationCenter = source('components/autark-os/NotificationCenter.tsx');
  const repository = source('repositories/recommendedActionRepository.ts');
  const client = source('api/SystemAPIClient.ts');

  assert.doesNotMatch(page, /RecommendedActionCard/);
  assert.doesNotMatch(notificationCenter, /sessionStorage|Dismiss current recommendation/);
  assert.match(notificationCenter, /dismissActionPopup/);
  assert.match(repository, /SystemAPIClient\.recommendedAction/);
  assert.doesNotMatch(client, /recommended-action\/\$\{encodeURIComponent\(actionId\)\}\/dismiss/);
});

test('Home app shortcuts deep-link to the specific managed or linked service', () => {
  const page = source('pages/OverviewPage/components/HomeDashboardPanels.tsx');

  assert.match(page, /applicationDeepLinkForManagedApp\(app\.id, \{ panel: 'manage' \}\)/);
  assert.match(page, /href=\{openUrl \|\| detailRoute\}/);
  assert.doesNotMatch(page, /Open<\/.*button/);
});

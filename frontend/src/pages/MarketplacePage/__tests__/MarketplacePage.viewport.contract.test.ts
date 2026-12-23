import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { test } from 'vitest';

const page = readFileSync(resolve(process.cwd(), 'src/pages/MarketplacePage/MarketplacePage.tsx'), 'utf8');
const appList = readFileSync(resolve(process.cwd(), 'src/pages/MarketplacePage/MarketplaceAppList.tsx'), 'utf8');

test('Discover keeps its first-run guidance without duplicating global recommendations', () => {
  assert.doesNotMatch(page, /CanonicalRecommendedAction/);
  assert.match(appList, /<StarterApps/);
  assert.doesNotMatch(page, /Recommended path/);
});

test('Discover uses a compact bounded workspace with browse, catalog, and inspector regions', () => {
  assert.match(page, /contained/);
  assert.match(page, /lg:h-\[calc\(100dvh-7\.25rem\)\]/);
  assert.match(page, /xl:grid-cols-\[12rem_minmax\(0,1fr\)_19rem\]/);
  assert.match(page, /<MarketplaceCatalogToolbar/);
  assert.match(page, /statusFilter=\{statusFilter\}/);
  assert.match(page, /onStatusFilterChange=\{setStatusFilter\}/);
  assert.doesNotMatch(page, /Showing new apps only|Hide installed/);
  assert.match(page, /<MarketplaceAppList/);
  assert.doesNotMatch(page, /function MarketplaceBrowseSidebar\([\s\S]*Start with one app/);
});

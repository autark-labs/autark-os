import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { test } from 'vitest';

const root = process.cwd();

function source(relativePath) {
  return readFileSync(resolve(root, relativePath), 'utf8');
}

test('Access page data loading is owned by the network repository', () => {
  const networkPage = source('src/pages/NetworkPage/NetworkPage.tsx');
  const networkRepository = source('src/repositories/networkRepository.ts');

  assert.doesNotMatch(networkPage, /setInterval|clearInterval|loadNetwork/);
  assert.doesNotMatch(networkPage, /NetworkAPIClient/);
  assert.match(networkPage, /useAccessNetworkRepository/);
  assert.doesNotMatch(networkPage, /useRemoveStalePrivateAccessMutation/);

  assert.match(networkRepository, /networkQueryKeys/);
  assert.match(networkRepository, /useAccessNetworkRepository/);
  assert.match(networkRepository, /invalidateNetworkQueries/);
  assert.doesNotMatch(networkRepository, /useRemoveStalePrivateAccessMutation/);
  assert.match(networkRepository, /refetchInterval:\s*10_000/);
});

test('Tailscale controls share repository queries instead of owning server state', () => {
  const controls = source('src/components/autark-os/TailscaleControlPopover.tsx');
  assert.match(controls, /useTailscaleStatusQuery\(\)/);
  assert.match(controls, /usePrivateAccessReconciliationQuery\(\)/);
  assert.match(controls, /invalidateNetworkQueries\(queryClient\)/);
  assert.doesNotMatch(controls, /NetworkAPIClient|useEffect|setStatus|setReconciliation/);
});

test('Access uses reviewed Compose jobs and waits for inventory instead of projecting a local move', () => {
  const page = source('src/pages/NetworkPage/NetworkPage.tsx');
  const board = source('src/pages/NetworkPage/ReachabilityMatrix.tsx');
  assert.match(page, /applicationState\?\.projects/);
  assert.match(board, /useAccessPreview/);
  assert.match(board, /reviewId: review.id/);
  assert.match(board, /useProjectAction/);
  assert.match(board, /useAutarkOsJobsQuery/);
  assert.doesNotMatch(page + board, /InstalledAppsAPIClient|SettingsChangeReview|<Dialog|setQueryData/);
});

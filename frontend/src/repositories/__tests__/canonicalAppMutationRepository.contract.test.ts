import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { test } from 'vitest';

const root = process.cwd();

function source(relativePath) {
  return readFileSync(resolve(root, relativePath), 'utf8');
}

test('app mutation results are synchronized through one canonical app-state helper', () => {
  const helperPath = 'src/repositories/canonicalAppMutationRepository.ts';
  assert.equal(existsSync(resolve(root, helperPath)), true);

  const helper = source(helperPath);
  assert.match(helper, /syncCanonicalAppMutationResult/);
  assert.match(helper, /setApplicationStateFromActionResultCache\(queryClient, result\)/);
  assert.match(helper, /setAutarkOsJobCache\(queryClient, result\)/);
  assert.doesNotMatch(helper, /setAutarkOsJobInApplicationStateCache|setRuntimeAppInApplicationStateCache/);
  assert.match(helper, /invalidateAutarkOsJobs\(queryClient\)/);
  assert.match(helper, /invalidateApplicationState\(queryClient\)/);
});

test('app-affecting repositories use canonical app-state synchronization after mutations', () => {
  const backupRepository = source('src/repositories/backupRepository.ts');
  const discoverRepository = source('src/repositories/discoverRepository.ts');
  const networkPage = source('src/pages/NetworkPage/NetworkPage.tsx');

  assert.match(backupRepository, /syncCanonicalAppMutationResult/);
  assert.match(backupRepository, /useRunAppBackupMutation[\s\S]*syncCanonicalAppMutationResult\(queryClient, job\)/);
  assert.match(backupRepository, /useRunFullBackupMutation[\s\S]*syncCanonicalAppMutationResult\(queryClient, job\)/);
  assert.match(backupRepository, /useRunRoutineBackupMutation[\s\S]*syncCanonicalAppMutationResult\(queryClient, job\)/);
  assert.match(backupRepository, /useRestoreBackupMutation[\s\S]*syncCanonicalAppMutationResult\(queryClient, job\)/);
  assert.match(backupRepository, /useVerifyRestorePointMutation[\s\S]*syncCanonicalAppMutationResult\(queryClient, job\)/);

  assert.match(discoverRepository, /syncCanonicalAppMutationResult/);
  assert.match(discoverRepository, /useProjectAction[\s\S]*syncCanonicalAppMutationResult\(client, job\)/);

  assert.match(networkPage, /syncCanonicalAppMutationResult/);
  assert.match(networkPage, /syncCanonicalAppMutationResult\(queryClient, result\)/);
  assert.doesNotMatch(networkPage, /setRuntimeAppInApplicationStateCache\(queryClient, result\.app\)/);
});

test('all three entries share one action with My Apps', () => {
  const editor = source('src/pages/MarketplacePage/ComposeDialog.tsx');
  const lifecycle = source('src/components/autark-os/ComposeProjects.tsx');
  const api = source('src/api/DiscoverAPIClient.ts');
  assert.match(editor, /useProjectAction/);
  assert.match(lifecycle, /useProjectAction/);
  assert.match(api, /discover\/projects/);
  assert.doesNotMatch(api, /discover\/apps|discover\/starters|install-preview/);
});

import { renderToStaticMarkup } from 'react-dom/server';
import { StaticRouter } from 'react-router-dom/server';
import { expect, test, vi } from 'vitest';
import { appBrowserAccessReason } from '@/lib/appBrowserAccess';
import type { AppRuntimeView } from '@/types/app';
import type { ApplicationView } from '@/types/applicationState';
import type { BackupReport, RestorePoint } from '@/types/backup';
import { BackupColumnNavigatorWorkspace } from '../../BackupsPage/BackupColumnNavigatorWorkspace';
import { buildApplicationSurfaceItems } from '../extensions/ApplicationsPage.liveModel';
import { ApplicationCard } from '../components/ApplicationCard';
import { ApplicationRecoveryTab } from '../managementTabs/ApplicationRecoveryTab';

const local = 'http://localhost:18001';
const saved = {
  id: 17, appName: 'Audiobookshelf', appId: 'audiobookshelf', scope: 'app',
  source: 'manual', status: 'completed', verificationStatus: 'verified', sizeBytes: 220,
  createdAt: '2026-12-26T12:00:00Z', verifiedAt: '2026-12-26T12:01:00Z',
} as RestorePoint;

vi.mock('@/repositories/jobRepository', () => ({
  useAutarkOsJobsQuery: () => ({ data: [] }),
  useAutarkOsJobQuery: () => ({ data: { steps: [{ status: 'succeeded', id: 'rollback:audiobookshelf' }] } }),
}));
vi.mock('@/repositories/backupRepository', () => ({
  useRestorePointInventory: () => ({ data: { pages: [{ items: [saved] }] } }),
  useRestorePointQuery: () => ({}),
}));

function itemFor(failed: boolean) {
  const runtime = {
    appId: 'audiobookshelf', appName: 'Audiobookshelf', state: 'ready',
    backupProtection: 'protected_by_restore_point',
    accessRoute: { localUrl: local, dashboardScope: 'local', privateLinkStatus: 'waiting', privateUrl: null },
  } as AppRuntimeView;
  const application = {
    id: runtime.appId, relationship: 'managed', runtime,
    availableActions: [{ id: 'open', kind: 'external', href: local, disabled: false }],
    issues: [{ severity: 'warning', summary: failed ? 'Check restored data' : 'Set up private access' }],
    operation: failed
      ? { kind: 'failed', jobType: 'backup_restore', label: 'Restore failed', message: 'Rolled back', jobId: 'job' }
      : { kind: 'idle' },
  } as ApplicationView;
  return buildApplicationSurfaceItems({ applications: [application] })[0];
}

function card(item: ReturnType<typeof itemFor>) {
  return renderToStaticMarkup(<StaticRouter location="/apps">
    <ApplicationCard item={item} onAction={vi.fn()} onSelect={vi.fn()} selected={false} />
  </StaticRouter>);
}

test('local readiness permits the server link without claiming a private link', () => {
  const item = itemFor(false);
  expect(item.state).toBe('ready');
  expect(item.access).toBe('Local only');
  expect(item.links?.privateUrl).toBeUndefined();
  expect(item.settings?.privateLinkStatus).toBe('waiting');
  expect(card(item)).toContain('Needs attention');
  expect(appBrowserAccessReason(item.href, 'localhost')).toBeNull();
  expect(appBrowserAccessReason(item.href, 'remote.example')).toMatch(/server-only/);
});

test('a verified archive and healthy process do not clear a failed restore', () => {
  const item = itemFor(true);
  expect(item.backup).toBe('Verified copy');
  expect(card(item)).toContain('Restore failed');
  const details = renderToStaticMarkup(<StaticRouter location="/apps">
    <ApplicationRecoveryTab item={item} onStart={vi.fn()} onEditSettings={vi.fn()} onReviewManagement={vi.fn()} />
  </StaticRouter>);
  expect(details).toContain('Rolled back');
  expect(details).toContain('/backups?app=audiobookshelf');
  expect(details).not.toContain('Start app');
  const available = { disabled: false, reason: '' };
  const report = {
    apps: [{ appId: saved.appId, appName: saved.appName, status: 'protected', backupAvailable: true,
      latestBackup: saved, restorePoints: [saved] }],
    settings: { timeZone: 'UTC', automaticBackupsEnabled: false },
    checkedAt: saved.createdAt, failedBackups: 0, totalApps: 1, protectedApps: 1,
  } as BackupReport;
  const history = renderToStaticMarkup(<StaticRouter location="/backups?app=audiobookshelf">
    <BackupColumnNavigatorWorkspace context={null} appIconUrlById={{}} report={report}
      appBackupAvailability={available} fullBackupAvailability={available} routineBackupAvailability={available}
      restoreAvailability={available} verifyAvailability={available} stale={false} refreshing={false} running={null}
      onCreateAppBackup={vi.fn()} onCreateFullBackup={vi.fn()} onOpenRestoreDetails={vi.fn()}
      onOpenRestorePlan={vi.fn()} onOpenSettings={vi.fn()} onRefresh={vi.fn()}
      onRunRoutineBackup={vi.fn()} onVerifyRestorePoint={vi.fn()} />
  </StaticRouter>);
  expect(history).toContain('Previously verified');
  expect(history).toContain('Review restore plan');
  expect(history).not.toMatch(/restore completed|restored successfully/i);
});

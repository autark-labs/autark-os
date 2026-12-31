import { useQuery } from '@tanstack/react-query';
import { storageReportOptions } from '@/repositories/storageRepository';
import { formatStorageBytes } from '../StoragePage/StoragePage.presentation';
import '@/components/autark-os/project-surface.css';
import { usePreloadAppPages } from '@/routePreload';
import { apiErrorMessage } from '@/api/httpClient';
import { HomeHero } from './components/HomeHero';
import { HomeActivity, RecentActivity, SystemStatusSummary, InstalledAppsLauncher } from './components/HomeDashboardPanels';
import { PageShell } from '@/components/layout/PageShell';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useSystemSummaryQuery } from '@/repositories/systemRepository';
import { homeSummaryAvailability, homeSystemMetrics } from './extensions/OverviewPage.systemStatus';

function OverviewPage() {
  const appState = useApplicationStateRepository();
  usePreloadAppPages(appState.freshness.hasUsableData);
  const summaryQuery = useSystemSummaryQuery();
  const summary = summaryQuery.data ?? null;
  const summaryError = summaryQuery.error ? apiErrorMessage(summaryQuery.error, 'Home status could not be loaded.') : null;

  const storage = useQuery(storageReportOptions);
  const disk = storage.isError ? null : storage.data?.dockerDisk;
  const freeSpace = disk && disk.totalBytes > 0 && disk.usableBytes >= 0 ? formatStorageBytes(disk.usableBytes) : undefined;
  const summaryAvailability = homeSummaryAvailability(summary, summaryError);
  const systemMetrics = homeSystemMetrics(summary, summaryAvailability);

  return (
    <PageShell className="library-page">
      <ExtensionActionTarget actionId="review-pro" routeId="home">
        <HomeHero
          freeSpace={freeSpace}
          refreshError={summaryError}
          onRefresh={() => { void summaryQuery.refetch(); void storage.refetch(); }}
          refreshing={summaryQuery.isFetching || storage.isFetching}
          summary={summary}
        />
        <HomeActivity />
      </ExtensionActionTarget>
      <ApplicationStateContent><InstalledAppsLauncher blocked={appState.blockedRegistrations.length > 0} apps={appState.installedProjects} stale={appState.freshness.phase === 'stale'} /></ApplicationStateContent>
      <div className="grid gap-6 xl:grid-cols-2">
        <SystemStatusSummary metrics={systemMetrics} disk={disk} />
        <RecentActivity apps={appState.installedProjects} />
      </div>
    </PageShell>
  );
}

export default OverviewPage;

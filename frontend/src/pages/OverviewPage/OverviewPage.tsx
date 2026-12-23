import { StarterApps } from "@/components/autark-os/StarterApps";
import { useOutletContext } from 'react-router-dom';
import { isManagedApplication } from '@/repositories/applicationStateRepository.logic';
import { usePreloadAppPages } from '@/routePreload';
import { useMemo } from 'react';
import { apiErrorMessage } from '@/api/httpClient';
import { HomeHero } from './components/HomeHero';
import { HomeActivity, SystemStatusSummary, InstalledAppsLauncher } from './components/HomeDashboardPanels';
import { PageShell } from '@/components/layout/PageShell';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useSystemSummaryQuery } from '@/repositories/systemRepository';
import { homeSummaryAvailability, homeSystemMetrics } from './extensions/OverviewPage.systemStatus';

function OverviewPage() {
  const { advanced } = useOutletContext<{ advanced: boolean }>();
  const appState = useApplicationStateRepository();
  usePreloadAppPages(appState.freshness.hasUsableData);
  const summaryQuery = useSystemSummaryQuery();
  const summary = summaryQuery.data ?? null;
  const summaryError = summaryQuery.error ? apiErrorMessage(summaryQuery.error, 'Home status could not be loaded.') : null;

  const apps = useMemo(() => appState.applications.filter(isManagedApplication), [appState.applications]);
  const deviceName = summary?.deviceName || 'Autark-OS';
  const summaryAvailability = homeSummaryAvailability(summary, summaryError);
  const systemMetrics = homeSystemMetrics(summary, summaryAvailability);

  return (
    <PageShell>
      <ExtensionActionTarget actionId="review-pro" routeId="home">
        <HomeHero
          deviceName={deviceName}
          refreshError={summaryError}
          onRefresh={() => void summaryQuery.refetch()}
          refreshing={summaryQuery.isFetching}
          summaryAvailability={summaryAvailability}
          summary={summary}
        >
          <ApplicationStateContent><InstalledAppsLauncher apps={apps} stale={appState.freshness.phase === 'stale'} /></ApplicationStateContent>
        </HomeHero>
      </ExtensionActionTarget>

      <StarterApps />
      <HomeActivity />
      {advanced && <SystemStatusSummary metrics={systemMetrics} />}

    </PageShell>
  );
}

export default OverviewPage;

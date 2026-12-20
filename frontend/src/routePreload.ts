import { useEffect } from 'react';
import { diagnosticsOptions } from './repositories/systemRepository';
import { appRoutes } from './appRouteManifest';
import { applicationStateQueryKey, applicationStateUpdatedAt } from './repositories/applicationStateRepository';
import { backupReportOptions } from './repositories/backupRepository';
import { discoverAppsOptions } from './repositories/discoverRepository';
import { prefetchAccess } from './repositories/networkRepository';
import { queryClient } from './repositories/queryClient';
import { storageReportOptions } from './repositories/storageRepository';
import type { ApplicationState } from './types/applicationState';

export const pageLoaders = {
  [appRoutes.home]: () => import('./pages/OverviewPage/OverviewPage'),
  [appRoutes.apps]: () => import('./pages/ApplicationsPage/ApplicationsPage').then(module => ({ default: module.ApplicationsPage })),
  [appRoutes.discover]: () => import('./pages/MarketplacePage/MarketplacePage'),
  [appRoutes.access]: () => import('./pages/NetworkPage/NetworkPage'),
  [appRoutes.backups]: () => import('./pages/BackupsPage/BackupsPage'),
  [appRoutes.storage]: () => import('./pages/StoragePage/StoragePage'),
  [appRoutes.activity]: () => import('./pages/MonitoringPage/MonitoringPage'),
  [appRoutes.diagnostics]: () => import('./pages/SupportPage/SupportPage'),
  [appRoutes.pro]: () => import('./pages/ProPage/ProPage'),
};

export function preloadRoute(path: string) {
  // Keep speculative failures silent. The actual route owns retry and error UI.
  const load = pageLoaders[path as keyof typeof pageLoaders];
  if (load) void load().catch(() => {});
  switch (path) {
    case appRoutes.discover:
      if (applicationStateUpdatedAt(queryClient.getQueryData<ApplicationState>(applicationStateQueryKey))) {
        void queryClient.prefetchQuery(discoverAppsOptions);
      }
      break;
    case appRoutes.diagnostics:
      void queryClient.prefetchQuery(diagnosticsOptions);
      break;
    case appRoutes.access:
      prefetchAccess(queryClient);
      break;
    case appRoutes.backups:
      void queryClient.prefetchQuery(backupReportOptions);
      break;
    case appRoutes.storage:
      void queryClient.prefetchQuery(storageReportOptions);
      break;
  }
}

export function usePreloadAppPages(inventoryReady: boolean) {
  useEffect(() => {
    if (!inventoryReady || queryClient.getQueryData(discoverAppsOptions.queryKey)) return;
    preloadRoute(appRoutes.apps);
    preloadRoute(appRoutes.discover);
  }, [inventoryReady]);
}

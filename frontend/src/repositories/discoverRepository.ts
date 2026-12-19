import { useCallback } from 'react';
import { queryOptions, useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { BackupAPIClient } from '@/api/BackupAPIClient';
import { DiscoverAPIClient } from '@/api/DiscoverAPIClient';
import { SystemAPIClient } from '@/api/SystemAPIClient';
import type { DiscoverAppView, DiscoverInstallPreview, DiscoverInstallRequestOptions } from '@/types/discover';
import type { AutarkOsJob } from '@/types/jobs';
import type { ApplicationStateRepositoryView } from './applicationStateRepository';
import { useStorageReportQuery } from './storageRepository';
import { syncCanonicalAppMutationResult } from './canonicalAppMutationRepository';
import { invalidateBackupQueries } from './backupRepository';
import { useSystemDoctorQuery } from './systemRepository';

export type DiscoverInstallMutationInput = {
  answers: Record<string, unknown>;
  appId: string;
  options?: DiscoverInstallRequestOptions;
};

export const discoverQueryKeys = {
  all: ['discover'] as const,
  apps: ['discover', 'apps'] as const,
  preview: (appId: string | null, answers: Record<string, unknown>) => ['discover', 'preview', appId, answers] as const,
  readiness: ['discover', 'readiness'] as const,
};

export const discoverAppsOptions = queryOptions({
  queryKey: discoverQueryKeys.apps,
  queryFn: () => DiscoverAPIClient.listApps(),
  staleTime: 10_000,
});

export function useDiscoverAppsQuery({ applications, freshness }: ApplicationStateRepositoryView) {
  // The catalog and inventory refresh independently. Only the shared snapshot owns actions and status.
  const select = useCallback((catalog: DiscoverAppView[]) => {
    const byId = new Map(applications.map(app => [app.id, app]));
    const views: DiscoverAppView[] = [];
    for (const view of catalog) {
      const application = byId.get(view.app.id);
      if (!application) return null;
      views.push({ ...view, application });
    }
    return views;
  }, [applications]);
  const enabled = freshness.hasUsableData;
  return useQuery({
    ...discoverAppsOptions,
    enabled,
    select,
    refetchInterval: 30_000,
  });
}

export function useDiscoverReadinessQuery(enabled: boolean) {
  const { data: doctor, refetch: refetchDoctor } = useSystemDoctorQuery();
  const { data: storage, refetch: refetchStorage } = useStorageReportQuery(enabled);
  const { data: onboarding, refetch: refetchOnboarding } = useQuery({
    queryKey: discoverQueryKeys.readiness,
    queryFn: () => SystemAPIClient.onboarding(),
    enabled,
    staleTime: 30_000,
    refetchInterval: 30_000,
  });
  const refetch = useCallback(async () => {
    if (enabled) await Promise.all([refetchOnboarding(), refetchStorage(), refetchDoctor()]);
  }, [enabled, refetchOnboarding, refetchStorage, refetchDoctor]);
  return { doctor, storage, onboarding, refetch };
}

export function useDiscoverInstallPreviewQuery(appId: string | null, answers: Record<string, unknown>, enabled = true) {
  return useQuery<DiscoverInstallPreview>({
    queryKey: discoverQueryKeys.preview(appId, answers),
    queryFn: () => DiscoverAPIClient.installPreview(appId || '', answers),
    enabled: Boolean(appId) && enabled,
    staleTime: 0,
  });
}

export function useDiscoverInstallMutation() {
  const queryClient = useQueryClient();
  return useMutation<AutarkOsJob, unknown, DiscoverInstallMutationInput>({
    mutationFn: ({ appId, answers, options = {} }) => DiscoverAPIClient.install(appId, answers, options),
    onSuccess: (job) => {
      syncCanonicalAppMutationResult(queryClient, job);
      void invalidateDiscoverQueries(queryClient);
    },
  });
}

export function useDiscoverBackupMutation() {
  const queryClient = useQueryClient();
  return useMutation<AutarkOsJob, unknown, { appId: string; planId: string }>({
    mutationFn: ({ appId, planId }) => BackupAPIClient.run(appId, planId),
    onSuccess: (job) => {
      syncCanonicalAppMutationResult(queryClient, job);
      void invalidateDiscoverQueries(queryClient);
      void invalidateBackupQueries(queryClient);
    },
  });
}

export function invalidateDiscoverQueries(queryClient: QueryClient) {
  return queryClient.invalidateQueries({ queryKey: discoverQueryKeys.all });
}

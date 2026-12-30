import { setAutarkOsJobCache } from './jobRepository';
import { useCallback } from 'react';
import { queryOptions, useMutation, useMutationState, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { BackupAPIClient } from '@/api/BackupAPIClient';
import { DiscoverAPIClient } from '@/api/DiscoverAPIClient';
import type { DiscoverAppView, DiscoverInstallPreview, DiscoverInstallRequestOptions } from '@/types/discover';
import type { AutarkOsJob } from '@/types/jobs';
import type { ApplicationStateRepositoryView } from './applicationStateRepository';
import { syncCanonicalAppMutationResult } from './canonicalAppMutationRepository';
import { invalidateBackupQueries } from './backupRepository';

export type DiscoverInstallMutationInput = {
  answers: Record<string, unknown>;
  appId: string;
  options: DiscoverInstallRequestOptions;
};

export const discoverQueryKeys = {
  all: ['discover'] as const,
  apps: ['discover', 'apps'] as const,
  preview: (appId: string | null, answers: Record<string, unknown>) => ['discover', 'preview', appId, answers] as const,
};

export function useCustomRecipes() {
  const client = useQueryClient();
  const library = useQuery({
    queryKey: ['discover', 'custom'],
    queryFn: DiscoverAPIClient.customLibrary,
    retry: false,
    staleTime: 0,
  });
  const preview = useMutation({ mutationFn: DiscoverAPIClient.previewCustom });
  const change = useMutation({
    mutationFn: DiscoverAPIClient.changeCustom,
    onSuccess: () => client.invalidateQueries({ queryKey: ['discover', 'custom'] }),
  });
  return { library, preview, change };
}

export function useConfigureCommunity() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: DiscoverAPIClient.configureCommunity,
    onSuccess: status => client.setQueryData(['discover', 'catalog-status'], status),
  });
}

export function useCatalogSourceStatus() {
  return useQuery({
    queryKey: ['discover', 'catalog-status'],
    queryFn: () => DiscoverAPIClient.catalogStatus(),
    retry: false,
    refetchInterval: query => query.state.data?.state === 'disabled' ? false : 30_000,
  });
}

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

export function useDiscoverInstallPreviewQuery(appId: string | null, answers: Record<string, unknown>, enabled = true) {
  return useQuery<DiscoverInstallPreview>({
    queryKey: discoverQueryKeys.preview(appId, answers),
    queryFn: () => DiscoverAPIClient.installPreview(appId || '', answers),
    enabled: Boolean(appId) && enabled,
    staleTime: 0,
  });
}

const installMutationKey = ['discover', 'install'] as const;

export function usePendingInstallIds() {
  return new Set(useMutationState({
    filters: { mutationKey: installMutationKey, status: 'pending' },
    select: mutation => (mutation.state.variables as DiscoverInstallMutationInput).appId,
  }));
}

export function useDiscoverInstallMutation() {
  const queryClient = useQueryClient();
  return useMutation<AutarkOsJob, unknown, DiscoverInstallMutationInput>({
    mutationKey: installMutationKey,
    mutationFn: ({ appId, answers, options }) => DiscoverAPIClient.install(appId, answers, options),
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

export function useProjectDraft() {
  const templates = useQuery({
    queryKey: ['discover', 'projects'], queryFn: DiscoverAPIClient.projectTemplates, staleTime: 0, retry: false,
  });
  const preview = useMutation({ mutationFn: DiscoverAPIClient.reviewProject });
  return { templates, preview };
}

export function useProjectAction() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: DiscoverAPIClient.runProject,
    onSuccess: job => setAutarkOsJobCache(client, job),
  });
}

import type { ProjectSamples } from '@/types/compose';
import { queryOptions, useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { DiscoverAPIClient } from '@/api/DiscoverAPIClient';
import { syncCanonicalAppMutationResult } from './canonicalAppMutationRepository';

export const discoverAppsOptions = queryOptions({
  queryKey: ['discover', 'projects'] as const,
  queryFn: DiscoverAPIClient.projectTemplates,
  staleTime: 60_000,
  retry: false,
});

export function useProjectCatalog() {
  return useQuery(discoverAppsOptions);
}

export function invalidateDiscoverQueries(queryClient: QueryClient) {
  return queryClient.invalidateQueries({ queryKey: discoverAppsOptions.queryKey });
}

export function useProjectSettings(id: string) {
  return useQuery({
    queryKey: ['project-settings', id],
    queryFn: () => DiscoverAPIClient.projectSettings(id),
    retry: false,
    gcTime: 0,
    refetchOnWindowFocus: false,
  });
}

// Reuse the check while the owner changes access for the same image.
export function useImagePlatform(image: string | undefined, reviewId: string | undefined) {
  return useQuery({
    queryKey: ['image-platform', image],
    enabled: !!image && !!reviewId,
    queryFn: ({ signal }) => DiscoverAPIClient.imagePlatform(reviewId!, signal),
    staleTime: Infinity,
    gcTime: 0,
    retry: false,
    refetchOnWindowFocus: false,
  });
}

export function useProjectLogs(id: string, service: string) {
  return useQuery({
    queryKey: ['project-logs', id, service],
    queryFn: ({ signal }) => DiscoverAPIClient.projectLogs(id, service, signal),
    retry: false,
    gcTime: 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });
}

export function useProjectPreview() {
  return useMutation({ mutationFn: DiscoverAPIClient.reviewProject });
}

export function useProjectAction() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: DiscoverAPIClient.runProject,
    onSuccess: job => syncCanonicalAppMutationResult(client, job),
  });
}

export const usageKey = ['project-usage'] as const;

export function useProjectUsage(enabled: boolean) {
  const client = useQueryClient();
  return useQuery({
    enabled,
    queryKey: usageKey,
    queryFn: async (): Promise<ProjectSamples> => {
      const readings = await DiscoverAPIClient.projectUsage();
      const previous = client.getQueryData<ProjectSamples>(usageKey);
      return Object.fromEntries(Object.entries(readings).map(([id, sample]) =>
        [id, [...(previous?.[id] ?? []).slice(-29), sample]]));
    },
    refetchInterval: 10_000,
    retry: false,
    gcTime: 0,
  });
}

export function useBackupInfo(id: string, enabled: boolean, version?: string) {
  return useQuery({
    queryKey: ['project-backup', id, version],
    queryFn: () => DiscoverAPIClient.backupInfo(id),
    enabled,
    gcTime: 0,
    retry: false,
  });
}

export function useProjectTransfer() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (request: () => ReturnType<typeof DiscoverAPIClient.restore>) => request(),
    onSuccess: job => syncCanonicalAppMutationResult(client, job),
    gcTime: 0,
    retry: false,
  });
}

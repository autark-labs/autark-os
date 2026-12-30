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

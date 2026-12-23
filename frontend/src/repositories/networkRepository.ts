import { useAutarkOsJobsQuery, setAutarkOsJobCache, latestActiveJob } from './jobRepository';
import { showActionNotification } from '@/lib/actionNotifications';
import { queryOptions, useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { NetworkAPIClient } from '@/api/NetworkAPIClient';
import type { NetworkDiagnosticsReport, PrivateAccessReconciliationReport, SystemSetupStatus, TailscaleDevice, TailscaleStatus } from '@/types/network';

const liveNetworkQueryOptions = {
  refetchInterval: 10_000,
  staleTime: 10_000,
};

const setupNetworkQueryOptions = {
  refetchInterval: 60_000,
  staleTime: 60_000,
};

export const networkQueryKeys = {
  all: ['network'] as const,
  tailscaleStatus: ['network', 'tailscale-status'] as const,
  tailscaleDevices: ['network', 'tailscale-devices'] as const,
  diagnostics: ['network', 'diagnostics'] as const,
  connectGuide: ['network', 'connect-guide'] as const,
  setupStatus: ['network', 'setup-status'] as const,
  privateAccessReconciliation: ['network', 'private-access-reconciliation'] as const,
};

export const privateAccessReconciliationQueryKey = networkQueryKeys.privateAccessReconciliation;

export type AccessNetworkRepositoryView = {
  diagnostics: NetworkDiagnosticsReport | null;
  diagnosticsError: unknown;
  devicesError: unknown;
  hasDeviceData: boolean;
  error: unknown;
  isFetching: boolean;
  isLoading: boolean;
  reconciliation: PrivateAccessReconciliationReport | null;
  reconciliationError: unknown;
  refresh: () => Promise<void>;
  setupStatus: SystemSetupStatus | null;
  tailnetDevices: TailscaleDevice[];
  tailscale: TailscaleStatus | null;
  updatedAt: Date | null;
};

const tailscaleStatusOptions = queryOptions({
  queryKey: networkQueryKeys.tailscaleStatus,
  queryFn: () => NetworkAPIClient.tailscaleStatus(),
  ...liveNetworkQueryOptions,
});
const tailscaleDevicesOptions = queryOptions({
  queryKey: networkQueryKeys.tailscaleDevices,
  queryFn: () => NetworkAPIClient.tailscaleDevices(),
  ...liveNetworkQueryOptions,
});
const diagnosticsOptions = queryOptions({
  queryKey: networkQueryKeys.diagnostics,
  queryFn: () => NetworkAPIClient.diagnostics(),
  ...liveNetworkQueryOptions,
});
export function usePrivateAccessSetup() {
  const client = useQueryClient();
  const jobs = useAutarkOsJobsQuery();
  const guide = useQuery({
    queryKey: networkQueryKeys.connectGuide,
    queryFn: () => NetworkAPIClient.connectGuide(),
    gcTime: 0,
    retry: false,
    refetchInterval: query => query.state.data?.enrollmentUrl ? 10_000 : false,
  });
  const enable = useMutation({
    mutationFn: NetworkAPIClient.enablePrivateAccess,
    onSuccess: job => setAutarkOsJobCache(client, job),
    onError: () => {
      void jobs.refetch();
      showActionNotification({ ok: false, severity: 'error', title: 'Setup could not be confirmed', message: 'Check Activity before trying again.' }, 'Private access');
    },
  });
  const type = 'prepare_private_access';
  const active = latestActiveJob(jobs.data, [type]);
  const latest = jobs.data?.find(job => job.type === type);
  return { guide, enable, busy: Boolean(active) || enable.isPending, failure: latest?.error?.message };
}

const setupStatusOptions = queryOptions({
  queryKey: networkQueryKeys.setupStatus,
  queryFn: () => NetworkAPIClient.setupStatus(),
  ...setupNetworkQueryOptions,
});
const privateAccessReconciliationOptions = queryOptions({
  queryKey: privateAccessReconciliationQueryKey,
  queryFn: () => NetworkAPIClient.privateAccessReconciliation(),
  ...liveNetworkQueryOptions,
});

export function prefetchAccess(client: QueryClient) {
  void client.prefetchQuery(tailscaleStatusOptions);
  void client.prefetchQuery(tailscaleDevicesOptions);
  void client.prefetchQuery(diagnosticsOptions);
  void client.prefetchQuery(setupStatusOptions);
  void client.prefetchQuery(privateAccessReconciliationOptions);
}

export function useTailscaleStatusQuery() {
  return useQuery(tailscaleStatusOptions);
}

export function useAccessNetworkRepository(): AccessNetworkRepositoryView {
  const queryClient = useQueryClient();
  const tailscaleQuery = useTailscaleStatusQuery();
  const devicesQuery = useQuery(tailscaleDevicesOptions);
  const diagnosticsQuery = useQuery(diagnosticsOptions);
  const setupQuery = useQuery(setupStatusOptions);
  const reconciliationQuery = usePrivateAccessReconciliationQuery();
  const queries = [tailscaleQuery, devicesQuery, diagnosticsQuery, setupQuery, reconciliationQuery];

  return {
    diagnostics: diagnosticsQuery.data ?? null,
    diagnosticsError: diagnosticsQuery.error,
    devicesError: devicesQuery.error,
    hasDeviceData: devicesQuery.data !== undefined,
    error: queries.find((query) => query.error)?.error ?? null,
    isFetching: queries.some((query) => query.isFetching),
    isLoading: queries.some((query) => query.isLoading),
    reconciliation: reconciliationQuery.data ?? null,
    reconciliationError: reconciliationQuery.error,
    refresh: () => invalidateNetworkQueries(queryClient),
    setupStatus: setupQuery.data ?? null,
    tailnetDevices: devicesQuery.data ?? [],
    tailscale: tailscaleQuery.data ?? null,
    updatedAt: oldestUpdatedAt(queries.map((query) => query.dataUpdatedAt)),
  };
}

export function usePrivateAccessReconciliationQuery() {
  return useQuery(privateAccessReconciliationOptions);
}

export function invalidateNetworkQueries(queryClient: QueryClient) {
  return queryClient.invalidateQueries({ queryKey: networkQueryKeys.all });
}

function oldestUpdatedAt(timestamps: number[]) {
  const oldest = Math.min(...timestamps);
  return Number.isFinite(oldest) && oldest > 0 ? new Date(oldest) : null;
}

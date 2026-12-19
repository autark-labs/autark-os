import { queryOptions, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { NetworkAPIClient } from '@/api/NetworkAPIClient';
import type { NetworkDiagnosticsReport, PrivateAccessReconciliationReport, SystemSetupStatus, TailscaleConnectGuide, TailscaleDevice, TailscaleStatus } from '@/types/network';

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
  guide: TailscaleConnectGuide | null;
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
const connectGuideOptions = queryOptions({
  queryKey: networkQueryKeys.connectGuide,
  queryFn: () => NetworkAPIClient.connectGuide(),
  ...setupNetworkQueryOptions,
});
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
  void client.prefetchQuery(connectGuideOptions);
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
  const guideQuery = useQuery(connectGuideOptions);
  const setupQuery = useQuery(setupStatusOptions);
  const reconciliationQuery = usePrivateAccessReconciliationQuery();
  const queries = [tailscaleQuery, devicesQuery, diagnosticsQuery, guideQuery, setupQuery, reconciliationQuery];

  return {
    diagnostics: diagnosticsQuery.data ?? null,
    diagnosticsError: diagnosticsQuery.error,
    devicesError: devicesQuery.error,
    hasDeviceData: devicesQuery.data !== undefined,
    error: queries.find((query) => query.error)?.error ?? null,
    guide: guideQuery.data ?? null,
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

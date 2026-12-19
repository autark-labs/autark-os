import { useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { ApplicationStateAPIClient } from '@/api/ApplicationStateAPIClient';
import type { ApplicationState, ApplicationStateFreshness, ApplicationView } from '@/types/applicationState';
import {
  accessByAppId,
  applications,
  applicationStateFreshness,
  applicationStateQueryKey,
  applicationStateUpdatedAt,
  catalogAppIsManaged,
  healthByAppId,
  telemetryByAppId,
} from './applicationStateRepository.logic';
import type { AppAccessCheck, AppHealthSnapshot, AppTelemetry } from '@/types/app';

export {
  accessByAppId,
  applications,
  applicationStateFreshness,
  applicationStateQueryKey,
  applicationStateUpdatedAt,
  catalogAppIsManaged,
  healthByAppId,
  telemetryByAppId,
};

export type ApplicationStateRepositoryView = {
  accessByAppId: Record<string, AppAccessCheck>;
  applications: ApplicationView[];
  freshness: ApplicationStateFreshness;
  healthByAppId: Record<string, AppHealthSnapshot>;
  telemetryByAppId: Record<string, AppTelemetry>;
  updatedAt: Date | null;
};

// updatedAt belongs to the inventory. Failed and running refreshes keep the same
// inventory timestamp, so they must still be allowed to update freshness.
function olderInventory(client: QueryClient, incoming: ApplicationState) {
  const current = applicationStateUpdatedAt(client.getQueryData<ApplicationState>(applicationStateQueryKey));
  const next = applicationStateUpdatedAt(incoming);
  return current && (!next || next < current);
}

async function readInventory(client: QueryClient, request: Promise<ApplicationState>) {
  const snapshot = await request;
  if (olderInventory(client, snapshot)) {
    throw new Error('The server returned older app information. Refresh to check again.');
  }
  return snapshot;
}

export function useApplicationStateQuery() {
  const queryClient = useQueryClient();
  return useQuery({
    queryKey: applicationStateQueryKey,
    queryFn: () => readInventory(queryClient, ApplicationStateAPIClient.get({
      refresh: !queryClient.getQueryData<ApplicationState>(applicationStateQueryKey),
    })),
    refetchInterval: 10_000,
    staleTime: 10_000,
  });
}

export function useApplicationStateRepository(): ApplicationStateRepositoryView & {
  applicationState: ApplicationState | undefined;
  error: unknown;
  isFetching: boolean;
  isLoading: boolean;
  refresh: () => Promise<ApplicationState | undefined>;
} {
  const query = useApplicationStateQuery();
  const queryClient = useQueryClient();
  const state = query.data;
  const error = query.error;
  const freshness = applicationStateFreshness(state, { transportError: error });
  return {
    accessByAppId: accessByAppId(state),
    applicationState: state,
    applications: applications(state),
    error,
    freshness,
    healthByAppId: healthByAppId(state),
    isFetching: query.isFetching,
    isLoading: query.isLoading,
    refresh: async () => {
      await queryClient.cancelQueries({ queryKey: applicationStateQueryKey });
      return queryClient.fetchQuery({
        queryKey: applicationStateQueryKey,
        queryFn: () => readInventory(queryClient, ApplicationStateAPIClient.refresh()),
        staleTime: 0,
        retry: false,
      });
    },
    telemetryByAppId: telemetryByAppId(state),
    updatedAt: applicationStateUpdatedAt(state),
  };
}

export function setApplicationStateFromActionResultCache(queryClient: QueryClient, result?: { applicationState?: ApplicationState | null } | null) {
  const state = result?.applicationState;
  if (!state || olderInventory(queryClient, state)) return false;
  queryClient.setQueryData(applicationStateQueryKey, state);
  return true;
}

export function invalidateApplicationState(queryClient: QueryClient) {
  return queryClient.invalidateQueries({ queryKey: applicationStateQueryKey });
}

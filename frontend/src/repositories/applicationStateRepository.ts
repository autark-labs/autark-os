import { useAutarkOsJobsQuery } from './jobRepository';
import { useMemo } from 'react';
import { useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { ApplicationStateAPIClient } from '@/api/ApplicationStateAPIClient';
import type { ApplicationState, ApplicationStateFreshness, ApplicationView } from '@/types/applicationState';
import {
  applications,
  managedProjects,
  completeOperation,
  otherApplications,
  visibleInventory,
  applicationStateFreshness,
  applicationStateQueryKey,
  applicationStateUpdatedAt,
  catalogAppIsManaged,
} from './applicationStateRepository.logic';

export {
  applications,
  applicationStateFreshness,
  applicationStateQueryKey,
  applicationStateUpdatedAt,
  catalogAppIsManaged,
};

export type ApplicationStateRepositoryView = {
  applications: ApplicationView[];
  freshness: ApplicationStateFreshness;
};

// A failed or running refresh retains the previous inventory timestamp.
// Order its freshness metadata separately so a late success cannot hide a warning.
function olderInventory(client: QueryClient, incoming: ApplicationState) {
  const cached = client.getQueryData<ApplicationState>(applicationStateQueryKey);
  const current = applicationStateUpdatedAt(cached)?.getTime();
  if (current === undefined) return false;
  const next = applicationStateUpdatedAt(incoming)?.getTime();
  if (next !== current) return next === undefined || next < current;
  const lastStart = Date.parse(cached?.refreshStartedAt ?? '');
  const nextStart = Date.parse(incoming.refreshStartedAt ?? '');
  return nextStart < lastStart;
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
  installedProjects: ReturnType<typeof managedProjects>;
  otherApplications: ApplicationView[];
  blockedRegistrations: ApplicationView[];
  completeOperation: string | null;
  isFetching: boolean;
  refresh: () => Promise<ApplicationState | undefined>;
} {
  const query = useApplicationStateQuery();
  const complete = completeOperation(useAutarkOsJobsQuery().data);
  const queryClient = useQueryClient();
  const freshness = applicationStateFreshness(query.data, { transportError: query.error });
  const state = useMemo(() => visibleInventory(query.data, freshness.phase), [query.data, freshness.phase]);
  const other = useMemo(() => otherApplications(state), [state]);
  return {
    applicationState: state,
    applications: applications(state),
    installedProjects: useMemo(() => managedProjects(state, complete), [state, complete]),
    completeOperation: complete,
    otherApplications: other,
    blockedRegistrations: other.filter(app => app.relationship === 'blocked' && !app.evidence),
    freshness,
    get isFetching() { return query.isFetching; },
    refresh: async () => {
      await queryClient.cancelQueries({ queryKey: applicationStateQueryKey });
      return queryClient.fetchQuery({
        queryKey: applicationStateQueryKey,
        queryFn: () => readInventory(queryClient, ApplicationStateAPIClient.refresh()),
        staleTime: 0,
        retry: false,
      });
    },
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

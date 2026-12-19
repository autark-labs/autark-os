import { useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import { JobsAPIClient } from '@/api/JobsAPIClient';
import type { AutarkOsJob } from '@/types/jobs';
import {
  JOB_FAMILIES,
  jobListRefetchInterval,
  activeJobs,
  activeJobsByFamily,
  currentJobStep,
  currentJobStepText,
  jobProgressPercent,
  jobTypeLabel,
  latestActiveJob,
  queuedJobText,
  terminalJob,
} from './jobRepository.logic';

export {
  JOB_FAMILIES,
  jobListRefetchInterval,
  activeJobs,
  activeJobsByFamily,
  currentJobStep,
  currentJobStepText,
  jobProgressPercent,
  jobTypeLabel,
  latestActiveJob,
  queuedJobText,
  terminalJob,
};

export const jobQueryKeys = {
  all: ['jobs'] as const,
  job: (jobId: string | null) => ['jobs', 'job', jobId] as const,
};

export function useAutarkOsJobsQuery() {
  return useQuery<AutarkOsJob[]>({
    queryKey: jobQueryKeys.all,
    queryFn: () => JobsAPIClient.list(),
    refetchInterval: (query) => jobListRefetchInterval(query.state.data),
    staleTime: 1_200,
  });
}

function jobOptions(jobId: string | null) {
  return {
    queryKey: jobQueryKeys.job(jobId),
    queryFn: () => JobsAPIClient.get(jobId || ''),
  };
}

export function fetchCurrentJob(queryClient: QueryClient, jobId: string) {
  return queryClient.fetchQuery({ ...jobOptions(jobId), staleTime: 0, retry: false });
}

export function useAutarkOsJobQuery(jobId: string | null, listedJobs?: AutarkOsJob[]) {
  const listed = listedJobs?.find(job => job.jobId === jobId);
  const query = useQuery<AutarkOsJob>({
    ...jobOptions(jobId),
    enabled: Boolean(jobId) && !listed,
    refetchInterval: (query) => terminalJob(query.state.data) ? false : 1_200,
  });
  return { ...query, data: listed ?? query.data, error: listed ? null : query.error };
}

export function setAutarkOsJobCache(queryClient: QueryClient, job?: AutarkOsJob | null) {
  if (!job) {
    return;
  }
  queryClient.setQueryData(jobQueryKeys.job(job.jobId), job);
  queryClient.setQueryData<AutarkOsJob[] | undefined>(jobQueryKeys.all, (current) => upsertJob(current, job));
}

export function invalidateAutarkOsJobs(queryClient: QueryClient) {
  return queryClient.invalidateQueries({ queryKey: jobQueryKeys.all });
}

export function useAutarkOsJobCache() {
  const queryClient = useQueryClient();
  return {
    invalidateJobs: () => invalidateAutarkOsJobs(queryClient),
    setJob: (job?: AutarkOsJob | null) => setAutarkOsJobCache(queryClient, job),
  };
}

function upsertJob(current: AutarkOsJob[] | undefined, job: AutarkOsJob) {
  const jobs = current ?? [];
  const found = jobs.some((candidate) => candidate.jobId === job.jobId);
  if (!found) {
    return [job, ...jobs];
  }
  return jobs.map((candidate) => candidate.jobId === job.jobId ? job : candidate);
}

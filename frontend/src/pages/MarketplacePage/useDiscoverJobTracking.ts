import { useQueryClient } from '@tanstack/react-query';
import { invalidateApplicationState } from '@/repositories/applicationStateRepository';
import { invalidateDiscoverQueries } from '@/repositories/discoverRepository';
import { invalidateStorageQueries } from '@/repositories/storageRepository';
import { useEffect, useState } from 'react';
import { activeJobs, latestActiveJob, terminalJob, useAutarkOsJobQuery, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import type { AutarkOsJob } from '@/types/jobs';

/** The list owns all progress. Keep each observed ID for detail fallback if it leaves the list. */
export function useDiscoverJobTracking(selectedId?: string) {
  const queryClient = useQueryClient();
  const [tracked, setTracked] = useState<Record<string, string>>({});
  const [backupJobId, setBackupJobId] = useState<string | null>(null);
  const jobsQuery = useAutarkOsJobsQuery();
  const installs = activeJobs(jobsQuery.data, ['install_app']);
  const activeInstalls = new Map(installs.map(job => [job.subjectId, job]));
  const installJobId = selectedId ? activeInstalls.get(selectedId)?.jobId ?? tracked[selectedId] : null;
  const recoveredBackupJob = latestActiveJob(jobsQuery.data, ['backup']);
  const installJobQuery = useAutarkOsJobQuery(installJobId ?? null, jobsQuery.data);
  const backupJobQuery = useAutarkOsJobQuery(backupJobId ?? recoveredBackupJob?.jobId ?? null, jobsQuery.data);
  const installJob = installJobQuery.data ?? null;
  const backupJob = backupJobQuery.data ?? null;
  const activeBackupId = backupJob && !terminalJob(backupJob) ? backupJob.jobId : recoveredBackupJob?.jobId;

  useEffect(() => {
    const observed = activeJobs(jobsQuery.data, ['install_app']);
    if (!observed.length) return;
    setTracked(previous => {
      const next = { ...previous };
      for (const job of observed) {
        if (job.subjectId) next[job.subjectId] = job.jobId;
      }
      return next;
    });
  }, [jobsQuery.data]);

  useEffect(() => {
    if (activeBackupId) setBackupJobId(activeBackupId);
  }, [activeBackupId]);

  const completedInstallId = installJob && terminalJob(installJob) ? installJob.jobId : null;
  const completedBackupId = backupJob && terminalJob(backupJob) ? backupJob.jobId : null;
  useEffect(() => {
    if (!completedInstallId && !completedBackupId) return;
    void invalidateApplicationState(queryClient);
    void invalidateDiscoverQueries(queryClient);
    void invalidateStorageQueries(queryClient);
  }, [completedInstallId, completedBackupId, queryClient]);

  return {
    progressError: installJobQuery.error || backupJobQuery.error || jobsQuery.error,
    retryProgress: () => Promise.all([jobsQuery.refetch(),
      ...(installJobId && !jobsQuery.data?.some(job => job.jobId === installJobId) ? [installJobQuery.refetch()] : []),
      ...(backupJobId && !jobsQuery.data?.some(job => job.jobId === backupJobId) ? [backupJobQuery.refetch()] : []),
    ]),
    backupJob,
    activeInstalls,
    installJob: installJob?.status === 'cancelled' ? null : installJob,
    setBackupJob: (job: AutarkOsJob) => setBackupJobId(job.jobId),
  };
}

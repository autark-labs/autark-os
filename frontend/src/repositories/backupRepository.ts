import { queryOptions, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { showJobNotification } from '@/lib/actionNotifications';
import { BackupAPIClient } from '@/api/BackupAPIClient';
import { syncCanonicalAppMutationResult } from './canonicalAppMutationRepository';
import { terminalJob } from './jobRepository';
import { invalidateStorageCleanupQueries } from './storageRepository';
import { systemQueryKeys } from './systemRepository';

export const backupOptions = queryOptions({
  queryKey: ['backups'] as const,
  queryFn: BackupAPIClient.list,
  staleTime: 5_000,
  refetchInterval: 30_000,
});

export function useAppBackups(enabled = true) {
  return useQuery({ ...backupOptions, enabled });
}

export function useBackupSets() {
  return useQuery({ queryKey: ['backups', 'sets'], queryFn: BackupAPIClient.sets, refetchInterval: 30_000 });
}

export function useBackupAction() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: BackupAPIClient.run,
    onSuccess: job => {
      syncCanonicalAppMutationResult(queryClient, job);
      if (terminalJob(job)) {
        showJobNotification(job);
        void invalidateStorageCleanupQueries(queryClient);
      }
    },
  });
}

const scheduleOptions = queryOptions({
  queryKey: ['backups', 'schedule'] as const,
  queryFn: BackupAPIClient.schedule,
  refetchInterval: 30_000,
});

export function useBackupSchedule(enabled = true) {
  return useQuery({ ...scheduleOptions, enabled });
}

export function useSaveBackupSchedule() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: BackupAPIClient.saveSchedule,
    onSuccess: (schedule, update) => {
      client.setQueryData(scheduleOptions.queryKey, schedule);
      if (update.changeDriveTo) void invalidateStorageCleanupQueries(client);
      else void client.invalidateQueries({ queryKey: systemQueryKeys.summary });
    },
  });
}

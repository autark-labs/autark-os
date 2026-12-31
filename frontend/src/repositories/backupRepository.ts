import { queryOptions, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { showJobNotification } from '@/lib/actionNotifications';
import { BackupAPIClient } from '@/api/BackupAPIClient';
import { syncCanonicalAppMutationResult } from './canonicalAppMutationRepository';
import { terminalJob } from './jobRepository';
import { invalidateStorageCleanupQueries } from './storageRepository';

export const backupOptions = queryOptions({
  queryKey: ['backups'] as const,
  queryFn: BackupAPIClient.list,
  staleTime: 5_000,
  refetchInterval: 30_000,
});

export function useAppBackups(enabled = true) {
  return useQuery({ ...backupOptions, enabled });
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

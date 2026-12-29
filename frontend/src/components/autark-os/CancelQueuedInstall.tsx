import { useMutation, useQueryClient } from '@tanstack/react-query';
import { JobsAPIClient } from '@/api/JobsAPIClient';
import { Button } from '@/components/ui/button';
import { showActionErrorNotification } from '@/lib/actionNotifications';
import { syncCanonicalAppMutationResult } from '@/repositories/canonicalAppMutationRepository';
import { invalidateAutarkOsJobs } from '@/repositories/jobRepository';
import type { AutarkOsJob } from '@/types/jobs';

export function CancelQueuedInstall({ job }: { job: AutarkOsJob }) {
  const client = useQueryClient();
  const cancel = useMutation({
    mutationFn: JobsAPIClient.cancel,
    onSuccess: result => { syncCanonicalAppMutationResult(client, result); },
    onError: error => {
      showActionErrorNotification(error, 'Could not cancel the install');
      void invalidateAutarkOsJobs(client);
    },
  });
  if (job.type !== 'install_app' || job.status !== 'queued') return null;
  return (
    <Button type="button" size="sm" variant="outline" disabled={cancel.isPending}
      aria-label={`Cancel queued install for ${job.subjectId}`} onClick={() => cancel.mutate(job.jobId)}>
      {cancel.isPending ? 'Cancelling…' : 'Cancel queued install'}
    </Button>
  );
}

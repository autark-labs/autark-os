import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ApplicationStateAPIClient } from '@/api/ApplicationStateAPIClient';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { showActionErrorNotification, showActionNotification } from '@/lib/actionNotifications';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { isManagedApplication } from '@/repositories/applicationStateRepository.logic';
import { syncCanonicalAppMutationResult } from '@/repositories/canonicalAppMutationRepository';
import type { ApplicationView } from '@/types/applicationState';

export function HomeShortcuts() {
  const { applications, freshness } = useApplicationStateRepository();
  const apps = applications.filter(isManagedApplication);
  const queryClient = useQueryClient();
  const update = useMutation({
    mutationFn: (app: ApplicationView) => ApplicationStateAPIClient.setHomeVisibility(app.id, app.appInstanceId, Boolean(app.hiddenFromHome)),
    onSuccess(applicationState, app) {
      syncCanonicalAppMutationResult(queryClient, { applicationState });
      const saved = applicationState.applications.find(item => item.appInstanceId === app.appInstanceId);
      if (applicationState.stale || !saved || saved.hiddenFromHome !== !app.hiddenFromHome) {
        showActionNotification({ severity: 'warning', title: 'Refresh app information to check your shortcuts' });
        return;
      }
      showActionNotification({ severity: 'success', title: saved.hiddenFromHome ? `${app.name} hidden from Home` : `${app.name} added to Home shortcuts` });
    },
    onError: error => showActionErrorNotification(error, 'Could not update Home shortcuts'),
  });

  if (!apps.length) return null;
  const stale = freshness.phase === 'stale';
  return (
    <Dialog>
      <DialogTrigger asChild><Button size="sm" variant="outline">Home shortcuts</Button></DialogTrigger>
      <DialogContent className="max-h-[85dvh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>Home shortcuts</DialogTitle>
          <DialogDescription>Home shows the first six visible shortcuts. Hiding an app hides all its shortcuts. Your apps and files stay in place.</DialogDescription>
        </DialogHeader>
        {stale && <p role="status">Refresh app information before changing shortcuts.</p>}
        <ul className="divide-y divide-border">
          {apps.map(app => (
            <li key={app.id} className="flex items-center justify-between gap-3 py-3">
              <span className="min-w-0 break-words">{app.name}</span>
              {app.appInstanceId ? (
                <Button disabled={stale || update.isPending} variant="outline" size="sm"
                  aria-label={`${app.hiddenFromHome ? 'Show' : 'Hide'} ${app.name} on Home`}
                  onClick={() => update.mutate(app)}>
                  {update.isPending && update.variables.id === app.id ? 'Saving…' : app.hiddenFromHome ? 'Show on Home' : 'Hide from Home'}
                </Button>
              ) : <span className="text-xs">Waiting for app information</span>}
            </li>
          ))}
        </ul>
      </DialogContent>
    </Dialog>
  );
}

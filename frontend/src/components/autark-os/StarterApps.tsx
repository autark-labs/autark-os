import { AppBrowserLink } from './AppBrowserLink';
import { useState } from 'react';
import { useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import betaScope from '@beta-scope';
import { DiscoverAPIClient, type StarterStatus } from '@/api/DiscoverAPIClient';
import { ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { showActionNotification } from '@/lib/actionNotifications';
import { AppPermissions } from '@/pages/MarketplacePage/MarketplaceAppInformation';
import { applicationDeepLinkForManagedApp } from '@/pages/ApplicationsPage/extensions/ApplicationsPage.deepLinks';
import { useApplicationStateRepository, invalidateApplicationState } from '@/repositories/applicationStateRepository';
import { applicationOpenUrl, isManagedApplication } from '@/repositories/applicationStateRepository.logic';
import { currentJobStepText, jobQueryKeys, useAutarkOsJobsQuery } from '@/repositories/jobRepository';

const starterKey = ['discover', 'starters'] as const;
const label = (id: string) => betaScope.apps.find(app => app.id === id)?.label ?? id;

function useStarterApproval(revision: string) {
  const client = useQueryClient();
  const [busy, setBusy] = useState(false);
  async function approve(choices: { appId: string; planId: string }[]) {
    setBusy(true);
    try {
      const status = await DiscoverAPIClient.approveStarters(revision, choices);
      await client.cancelQueries({ queryKey: starterKey });
      client.setQueryData(starterKey, status);
      void client.invalidateQueries({ queryKey: jobQueryKeys.all });
      const paused = status.phase === 'paused';
      showActionNotification({
        severity: paused ? 'warning' : 'success',
        title: paused ? 'Review your starter apps' : choices.length ? 'Starter installation started' : 'Starter list dismissed',
      });
    } catch {
      void client.invalidateQueries({ queryKey: starterKey });
      showActionNotification({ severity: 'error', title: 'Could not confirm your starter list', message: 'Check the current list on Home before trying again.' });
    } finally {
      setBusy(false);
    }
  }
  return { approve, busy };
}

export function StarterReview({ ids, revision, disabled, finish }: {
  ids: string[];
  revision: string;
  disabled?: boolean;
  finish?: (start: () => Promise<void>) => Promise<void>;
}) {
  const { approve, busy } = useStarterApproval(revision);
  const inventory = useApplicationStateRepository();
  const [skipped, setSkipped] = useState<string[]>([]);
  const plans = useQueries({ queries: ids.map(id => ({
    queryKey: ['starter-plan', revision, id],
    queryFn: async () => {
      const { app } = await DiscoverAPIClient.getApp(id);
      const preview = await DiscoverAPIClient.starterPreview(id);
      return { app, preview };
    },
    retry: false,
    refetchOnWindowFocus: false,
    refetchOnMount: 'always' as const,
  })) });
  const choices = ids.flatMap((appId, i) => {
    const preview = plans[i].data?.preview;
    const view = inventory.applications.find(item => item.id === appId);
    return !skipped.includes(appId) && inventory.freshness.isCurrent && view?.relationship === 'available'
      && view.primaryAction.id === 'review_setup' && !view.primaryAction.disabled
      && !plans[i].isFetching && !plans[i].isError && preview?.valid && preview.planId
      ? [{ appId, planId: preview.planId }] : [];
  });
  const count = ids.length - skipped.length;
  const start = () => approve(choices);
  return (
    <section className="grid min-w-0 gap-3 text-sm">
      <h3 className="text-lg font-semibold">Review your apps</h3>
      <p>Autark will create and manage these apps one at a time. You can leave while they install. If anything needs attention, the list pauses.</p>
      {ids.map((id, i) => {
        const plan = plans[i];
        const skippedApp = skipped.includes(id);
        const data = plan.data;
        // The protection section already explains opting out and any required safety checkpoints.
        const backupWarningShown = data?.preview.sections.some(section =>
          section.id === 'protect' && section.items.some(item => item.tone === 'warning'));
        return (
          <div key={id} className="grid min-w-0 gap-2 rounded-xl border border-border p-4 [overflow-wrap:anywhere]">
            <div className="flex items-center justify-between">
              <strong>{label(id)}</strong>
              {!finish && <Button type="button" variant="ghost" disabled={busy} onClick={() => setSkipped(skippedApp ? skipped.filter(value => value !== id) : [...skipped, id])}>
                {skippedApp ? 'Include' : 'Skip'} {label(id)}
              </Button>}
            </div>
            {!skippedApp && (plan.isFetching ? <p role="status">Checking installation…</p>
              : plan.isError || !data ? <Button type="button" variant="outline" onClick={() => void plan.refetch()}>Retry review for {label(id)}</Button>
              : <>
                {data.preview.sections.filter(section => ['connect', 'protect'].includes(section.id)).flatMap(section =>
                  section.items.map(item => <p key={section.id + item.label} className={item.tone === 'warning' ? 'text-amber-200' : undefined}>{item.label} {item.description}</p>))}
                <p>{data.app.access.requiresFirstRunSetup ? 'After installation' : 'Optional customization'} · {data.app.usage.setupSteps[1]}</p>
                {id === 'syncthing' && <p>Syncthing can use internet discovery and relays to connect paired devices. Your files sync only with devices you choose.</p>}
                <AppPermissions app={data.app} plan={data.preview.technicalDetails} />
                {[...data.preview.blockingIssues, ...data.preview.warnings.filter(issue => !backupWarningShown || issue.fieldId !== 'backupPolicy')].map(issue => <p key={issue.message} className="text-amber-200">{issue.message}</p>)}
                {!choices.some(choice => choice.appId === id) && <p role="alert">Unavailable for automatic installation. Review in Discover or {finish ? 'go back to edit your choices' : 'skip this app'}.</p>}
              </>)}
          </div>
        );
      })}
      {finish && <p>Install finishes server setup and starts the queue. Save for later finishes setup without installing anything. Find your list on Home or in Discover.</p>}
      {count > 0 && <ProjectPrimaryButton className="justify-self-end" type="button" disabled={disabled || busy || count !== choices.length}
        onClick={() => void (finish ? finish(start) : start())}>Install {count} {count === 1 ? 'app' : 'apps'}</ProjectPrimaryButton>}
      {!finish && <Button type="button" variant="outline" disabled={busy} onClick={() => void approve([])}>Dismiss list and keep installed apps</Button>}
    </section>
  );
}

function StarterProgress({ status }: { status: StarterStatus }) {
  const jobs = useAutarkOsJobsQuery();
  const job = jobs.data?.find(item => item.jobId === status.jobId);
  const running = status.phase === 'running';
  return <>
    {running && <p role="status">Installing {label(status.pending[0])} · {job ? currentJobStepText(job) : 'Checking progress'}</p>}
    {running && status.pending.length > 1 && <p>Waiting · {status.pending.slice(1).map(label).join(', ')}</p>}
    {status.phase === 'paused' && <p role="alert">{label(status.pending[0])} needs attention. {job?.error?.message || 'Check My Apps and review the latest plan below. You can skip this app and install the others.'}</p>}
    {status.installed.map(item => <InstalledStarter key={item.instanceId} {...item} />)}
    {!running && !!status.pending.length && <StarterReview key={status.revision} ids={status.pending} revision={status.revision} />}
  </>;
}

function InstalledStarter({ appId, instanceId }: StarterStatus['installed'][number]) {
  const inventory = useApplicationStateRepository();
  const { data } = useQuery({ queryKey: ['starter-guide', appId], queryFn: () => DiscoverAPIClient.getApp(appId) });
  const view = inventory.applications.find(item => item.id === appId && item.appInstanceId === instanceId && isManagedApplication(item));
  const url = inventory.freshness.isCurrent && applicationOpenUrl(view);
  if (!url || !data) return <Link to={applicationDeepLinkForManagedApp(appId)}>Check {label(appId)} in My Apps</Link>;
  return <div className="grid gap-2">
    <strong>{label(appId)} · {data.app.access.requiresFirstRunSetup ? 'First-time setup' : 'Ready to open'}</strong>
    {data.app.access.requiresFirstRunSetup && <ol className="list-decimal pl-5 text-sm">{data.app.usage.setupSteps.map(step => <li key={step}>{step}</li>)}</ol>}
    <AppBrowserLink className="underline" href={url} target="_blank" rel="noopener noreferrer">Open {label(appId)}</AppBrowserLink>
  </div>;
}

export function StarterApps() {
  const client = useQueryClient();
  const query = useQuery({
    queryKey: starterKey,
    queryFn: async () => {
      const status = await DiscoverAPIClient.starters();
      const previous = client.getQueryData<StarterStatus>(starterKey);
      if (previous && previous.revision !== status.revision) {
        void invalidateApplicationState(client);
        void client.invalidateQueries({ queryKey: jobQueryKeys.all });
      }
      return status;
    },
    refetchInterval: query => query.state.data?.phase === 'running' ? 2000 : false,
  });
  const status = query.data;
  const { approve, busy } = useStarterApproval(status?.revision ?? '');
  if (query.isError) return <Button variant="outline" onClick={() => void query.refetch()}>Retry loading starter apps</Button>;
  if (!status || status.phase === 'empty') return null;
  const title = {
    running: 'Installing ' + label(status.pending[0]),
    saved: 'Review saved apps',
    paused: 'Starter apps need attention',
    complete: 'Review installed apps',
  }[status.phase];
  return <Dialog>
    <DialogTrigger asChild><Button className="mb-2 max-w-full justify-self-start" variant="outline">{title}</Button></DialogTrigger>
    <DialogContent className="max-h-[90dvh] overflow-auto">
      <DialogTitle>{title}</DialogTitle>
      <DialogDescription>Follow each installation in Activity. Closing this window keeps your choices.</DialogDescription>
      <StarterProgress status={status} />
      {status.phase === 'complete' && <Button disabled={busy} onClick={() => void approve([])}>Done</Button>}
    </DialogContent>
  </Dialog>;
}

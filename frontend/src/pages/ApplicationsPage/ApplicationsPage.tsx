import { useState } from 'react';
import { AppWindow, Plus, RefreshCw, Settings } from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { ProjectControls } from '@/components/autark-os/ComposeProjects';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { PageHeader } from '@/components/layout/PageHeader';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectDarkControlButton as Control, ProjectOpenButton, ProjectPrimaryButton as Primary } from '@/components/primitives/ProjectButtons';
import { ProjectPanel } from '@/components/primitives/Surface';
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogDescription } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useProjectCatalog } from '@/repositories/discoverRepository';
import { activeJobs, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import { projectUrl } from '@/types/compose';
import { EditProjectDialog } from '../MarketplacePage/ComposeDialog';
import { applicationDeepLinkForManagedApp } from './extensions/ApplicationsPage.deepLinks';

export function ApplicationsPage() {
  const state = useApplicationStateRepository();
  const catalog = useProjectCatalog();
  const jobs = useAutarkOsJobsQuery();
  const [editing, setEditing] = useState<{ id: string; compose: boolean }>();
  const [search, setSearch] = useState('');
  const [params, setParams] = useSearchParams();
  const projects = state.applicationState?.projects ?? [];
  const focus = params.get('focus')?.replace(/^managed:/, '') ?? params.get('review');
  const selected = projects.find(app => app.id === focus);
  const templates = new Map(catalog.data?.map(t => [t.id, t]));
  const guide = selected?.template && templates.get(selected.template)?.guide;
  const pending = activeJobs(jobs.data).filter(job => job.type === 'install_app' && job.subjectId?.startsWith('project-')
    && !projects.some(app => app.id === job.subjectId));
  const matches = projects.filter(app => app.name.toLowerCase().includes(search.trim().toLowerCase()));
  const stale = state.freshness.phase === 'stale';
  return <PageShell>
    <ExtensionActionTarget actionId="review-app" routeId="apps">
      <PageHeader icon={AppWindow} title="My Apps" description="Open your apps and manage their services and data.">
        <Control disabled={state.isFetching} onClick={() => void state.refresh().catch(() => undefined)}><RefreshCw />Refresh status</Control>
        <Primary asChild><Link to="/discover"><Plus />Add app</Link></Primary>
      </PageHeader>
    </ExtensionActionTarget>
    <ApplicationStateContent>
      {stale && <p role="alert">Showing the last known status. Refresh before managing apps.</p>}
      {pending.map(job => <JobProgress job={job} key={job.jobId} compact />)}
      {!!state.applications.length && <ProjectPanel tone="warning">
        <h2 className="font-semibold">Found on this server</h2>
        <p className="my-2 text-sm">These resources are outside the current Compose library. Their files and containers have been left in place.</p>
        {state.applications.map(app => <p key={app.id}>{app.name} · {app.relationshipLabel}</p>)}
      </ProjectPanel>}
      {!projects.length && !pending.length && <ProjectPanel className="grid justify-items-center gap-3 py-12 text-center">
        <AppWindow className="size-10 text-primary" />
        <h2 className="text-xl font-semibold">No apps installed yet</h2>
        <p className="text-muted-foreground">Choose an app in Discover, enter an image or paste a Compose file.</p>
        <Primary asChild><Link to="/discover">Open Discover</Link></Primary>
      </ProjectPanel>}
      {projects.length > 0 && <Input type="search" aria-label="Search my apps" placeholder="Search my apps" value={search} onChange={e => setSearch(e.target.value)} />}
      {projects.length > 0 && !matches.length && <p>No apps match your search.</p>}
      <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
        {matches.map(app => {
          const url = !stale && app.status === 'Running' ? projectUrl(app) : null;
          const job = activeJobs(jobs.data).find(item => item.subjectId === app.id);
          return <ProjectPanel as="article" key={app.id} className="flex min-w-0 flex-col gap-3">
            <div className="flex items-center gap-3">
              <ProjectIcon template={templates.get(app.template ?? '')} />
              <div className="min-w-0">
                <h2 className="break-words text-base font-semibold">{app.name}</h2>
                <span className="text-sm text-muted-foreground">{app.status} · {app.port ? (app.address === '127.0.0.1' ? 'Server only' : 'Local network') + ' · ' + app.port : 'No web interface'}</span>
              </div>
            </div>
            {job && <JobProgress job={job} subjectLabel={app.name} compact />}
            <div className="mt-auto flex flex-wrap items-center gap-2">
              {url && <ProjectOpenButton asChild><a target="_blank" rel="noopener noreferrer" href={url}>Open app</a></ProjectOpenButton>}
              <Control asChild><Link to={applicationDeepLinkForManagedApp(app.id)}><Settings />Manage</Link></Control>
            </div>
          </ProjectPanel>;
        })}
      </div>
      {selected && editing?.id === selected.id
        ? <EditProjectDialog key={selected.id} project={selected} source={editing.compose ? 'compose' : undefined} template={templates.get(selected.template ?? '')} close={() => setEditing(undefined)} />
        : selected && <Dialog open onOpenChange={open => { if (!open) setParams({}, { replace: true }); }}>
        <DialogContent className="max-h-[90dvh] min-w-0 grid-cols-1 overflow-y-auto sm:max-w-xl">
          <DialogHeader>
            <DialogTitle className="break-words">{selected.name}</DialogTitle>
            <DialogDescription>Running services may still need time to start or require setup inside the app.</DialogDescription>
          </DialogHeader>
          {guide && <a className="w-fit text-primary underline" href={guide} target="_blank" rel="noopener noreferrer">Setup guide ↗</a>}
          {stale ? <p role="alert">App information is out of date. Close this window and refresh status.</p> : <ProjectControls project={selected} onEdit={compose => setEditing({ id: selected.id, compose })} />}
        </DialogContent>
      </Dialog>}
    </ApplicationStateContent>
  </PageShell>;
}

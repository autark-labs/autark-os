import { useState, type CSSProperties } from 'react';
import { AppWindow, ArrowUpRight, ChevronRight, Plus, RefreshCw, Settings2 } from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { apiErrorMessage } from '@/api/httpClient';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { ProjectControls, StartProject, useLifecycleAction } from '@/components/autark-os/ComposeProjects';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { RestoreProject } from '@/components/autark-os/ProjectBackup';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { ProjectDialogContent, ProjectDialogBody } from '@/components/autark-os/ProjectDialogContent';
import { LibraryFilters, LibraryHeader } from '@/components/autark-os/ProjectLibrary';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectDarkControlButton as Control, ProjectPrimaryButton as Primary } from '@/components/primitives/ProjectButtons';
import { ProjectPanel } from '@/components/primitives/Surface';
import { Dialog, DialogHeader, DialogTitle, DialogDescription } from '@/components/ui/dialog';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useProjectCatalog, useProjectUsage } from '@/repositories/discoverRepository';
import { useHostMetrics } from '@/repositories/monitoringRepository';
import { activeJobs, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import { projectAudience, projectStopped, projectUrl, type ProjectView, type ProjectUsage, type ProjectTemplate } from '@/types/compose';
import type { AutarkOsJob } from '@/types/jobs';
import { EditProjectDialog } from '../MarketplacePage/ComposeDialog';
import { applicationDeepLinkForManagedApp } from './extensions/ApplicationsPage.deepLinks';
import { AppTotals, projectColor, ProjectReadings } from './ProjectReadings';

function ProjectCard({
  app,
  template,
  samples,
  job,
  stale,
}: {
  app: ProjectView;
  template?: ProjectTemplate;
  samples?: ProjectUsage[];
  job?: AutarkOsJob;
  stale: boolean;
}) {
  const { mutation, run } = useLifecycleAction();
  const url = app.status === 'Running' ? projectUrl(app) : null;
  const manage = applicationDeepLinkForManagedApp(app.id);
  const ready = !stale && !job && !mutation.isPending;
  const quick = 'relative flex items-center gap-1 rounded-full bg-slate-700/80 px-4 py-2 text-cyan-200 hover:bg-slate-600';
  return (
    <article
      className="project-card relative flex min-w-0 flex-col gap-5 rounded-2xl border border-white/10 p-5"
      style={{ '--project-tone': projectColor(app) } as CSSProperties}
    >
      <div className="flex items-center gap-3">
        <ProjectIcon template={template} name={app.name} />
        <div className="min-w-0">
          <h2 className="text-lg font-semibold tracking-tight [overflow-wrap:anywhere]">{app.name}</h2>
          <span
            className={'flex items-center gap-1.5 text-xs ' + (app.status === 'Running' ? 'text-emerald-200' : 'text-slate-300')}
          >
            <span className="size-1.5 rounded-full bg-current" />
            {app.status}
          </span>
        </div>
        <ChevronRight className="ml-auto size-4 shrink-0 text-slate-300" />
      </div>
      <ProjectReadings project={app} samples={samples} />
      {job && <JobProgress job={job} subjectLabel={app.name} compact />}
      {mutation.error && <p role="alert">{apiErrorMessage(mutation.error)}</p>}
      <div className="mt-auto flex min-h-12 items-center justify-between gap-2 border-t border-white/10 pt-3 text-[13px] font-semibold">
        <Link
          className="flex items-center gap-2 text-slate-200 after:absolute after:inset-0 after:rounded-2xl hover:text-white"
          aria-label={'Manage ' + app.name}
          to={manage}
        >
          <Settings2 className="size-4" />
          Manage
        </Link>
        {ready &&
          (projectStopped(app) ? (
            <StartProject start={() => run(app, 'start')} />
          ) : url ? (
            <a className={quick} href={url} target="_blank" rel="noopener noreferrer">
              Open
              <ArrowUpRight className="size-4" />
            </a>
          ) : (
            app.port > 0 &&
            app.status === 'Running' && (
              <Link className={quick} to={manage}>
                Access
              </Link>
            )
          ))}
      </div>
    </article>
  );
}

export function ApplicationsPage() {
  const state = useApplicationStateRepository();
  const catalog = useProjectCatalog();
  const jobs = useAutarkOsJobsQuery();
  const [editing, setEditing] = useState<{ id: string; compose: boolean }>();
  const [search, setSearch] = useState('');
  const [filter, setFilter] = useState('');
  const [params, setParams] = useSearchParams();
  const projects = state.applicationState?.projects ?? [];
  const focus = params.get('focus')?.replace(/^managed:/, '') ?? params.get('review');
  const selected = projects.find(app => app.id === focus);
  const templates = new Map(catalog.data?.map(t => [t.id, t]));
  const template = templates.get(selected?.template ?? '');
  const active = activeJobs(jobs.data);
  const pending = active.filter(
    job => ['install_app', 'backup_restore'].includes(job.type) && job.subjectId?.startsWith('project-') && !projects.some(app => app.id === job.subjectId),
  );
  const matches = projects.filter(
    app =>
      app.name.toLowerCase().includes(search.trim().toLowerCase()) &&
      (!filter ||
        (filter === 'Server only'
          ? projectAudience(app) === 'Server only'
          : filter === 'Stopped'
            ? projectStopped(app)
            : app.status === filter)),
  );
  const stale = state.freshness.phase === 'stale';
  const usage = useProjectUsage(!stale && projects.some(app => !projectStopped(app)));
  const metrics = useHostMetrics(!stale && projects.length > 0);
  const samples = stale || usage.isError ? undefined : usage.data;
  return (
    <PageShell className="library-page">
      <ExtensionActionTarget actionId="review-app" routeId="apps">
        <LibraryHeader title="My Apps" search={search} onSearch={setSearch}>
          <Control
            size="icon"
            aria-label="Refresh status"
            title="Refresh status"
            disabled={state.isFetching || usage.isFetching}
            onClick={() => {
              void state.refresh().catch(() => undefined);
              if (usage.isEnabled) void usage.refetch();
            }}
          >
            <RefreshCw />
          </Control>
          <RestoreProject />
          <Primary size="lg" asChild>
            <Link to="/discover">
              <Plus />
              Add app
            </Link>
          </Primary>
        </LibraryHeader>
      </ExtensionActionTarget>
      <ApplicationStateContent>
        {stale && <p role="alert">Showing the last known status. Refresh before managing apps.</p>}
        {pending.map(job => (
          <JobProgress job={job} key={job.jobId} compact />
        ))}
        {!!state.applications.length && (
          <ProjectPanel tone="warning">
            <h2 className="font-semibold">Found on this server</h2>
            <p className="my-2 text-sm">
              These resources are outside the current Compose library. Their files and containers have been left in place.
            </p>
            {state.applications.map(app => (
              <p key={app.id}>
                {app.name} · {app.relationshipLabel}
              </p>
            ))}
          </ProjectPanel>
        )}
        {!projects.length && !pending.length && (
          <ProjectPanel className="grid justify-items-center gap-3 py-12 text-center">
            <AppWindow className="size-10 text-primary" />
            <h2 className="text-xl font-semibold">No apps installed yet</h2>
            <p className="text-muted-foreground">Choose an app in Discover, enter an image or paste a Compose file.</p>
            <Primary asChild>
              <Link to="/discover">Open Discover</Link>
            </Primary>
          </ProjectPanel>
        )}
        {projects.length > 0 && (
          <>
            <AppTotals projects={projects} samples={samples} capacity={metrics.data?.totalMemoryBytes} />
            <LibraryFilters filters={['Running', 'Stopped', 'Server only']} value={filter} change={setFilter} />
            {!matches.length && <p>No apps match your search.</p>}
            <div className="grid grid-cols-[repeat(auto-fit,minmax(min(19rem,100%),1fr))] gap-5">
              {matches.map(app => (
                <ProjectCard
                  key={app.id}
                  app={app}
                  stale={stale}
                  template={templates.get(app.template ?? '')}
                  samples={samples?.[app.id]}
                  job={active.find(item => item.subjectId === app.id)}
                />
              ))}
            </div>
          </>
        )}
        {selected && (
          <Dialog
            open
            onOpenChange={open => {
              if (!open) {
                setEditing(undefined);
                setParams({}, { replace: true });
              }
            }}
          >
            <ProjectDialogContent light>
              {editing?.id === selected.id ? (
                <EditProjectDialog
                  key={selected.id}
                  project={selected}
                  source={editing.compose ? 'compose' : undefined}
                  template={template}
                  close={() => setEditing(undefined)}
                />
              ) : (
                <ProjectDialogBody>
                  <DialogHeader>
                    <div className="flex items-center gap-3 pr-8">
                      <ProjectIcon template={template} name={selected.name} className="size-14" />
                      <div className="min-w-0">
                        <p className="text-xs font-semibold text-cyan-800">Manage app</p>
                        <DialogTitle className="text-2xl">{selected.name}</DialogTitle>
                      </div>
                    </div>
                    <DialogDescription className="sr-only">Open your apps and manage their services and data.</DialogDescription>
                  </DialogHeader>
                  <p className="flex items-center gap-3 text-xs font-medium text-slate-600">
                    <span className={selected.status === 'Running' ? 'text-emerald-800' : ''}>● {selected.status}</span>
                    {projectAudience(selected)}
                  </p>
                  <div className="rounded-xl bg-slate-200/80 p-4">
                    <ProjectReadings project={selected} samples={samples?.[selected.id]} />
                  </div>
                  {stale ? (
                    <p role="alert">App information is out of date. Close this window and refresh status.</p>
                  ) : (
                    <ProjectControls
                      project={selected}
                      guide={template?.guide}
                      onEdit={compose => setEditing({ id: selected.id, compose })}
                    />
                  )}
                </ProjectDialogBody>
              )}
            </ProjectDialogContent>
          </Dialog>
        )}
      </ApplicationStateContent>
    </PageShell>
  );
}

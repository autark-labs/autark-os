import { accessDeepLinkForManagedApp } from '../NetworkPage/extensions/NetworkPage.deepLinks';
import { useState, type CSSProperties } from 'react';
import { AppWindow, ArchiveRestore, ArrowUpRight, ChevronRight, Clock3, LoaderCircle, Plus, RefreshCw, Settings2 } from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { apiErrorMessage } from '@/api/httpClient';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { ProjectControls, StartProject, useLifecycleAction } from '@/components/autark-os/ComposeProjects';
import { JobTrack } from '@/components/autark-os/JobFeedback';
import { openInstallActivity } from '@/lib/actionNotifications';
import { installationTemplate, projectJobName, projectJobPhase } from '@/lib/actionNotifications.logic';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { ProjectDialogContent, ProjectDialogBody } from '@/components/autark-os/ProjectDialogContent';
import { LibraryFilters, LibraryHeader } from '@/components/autark-os/ProjectLibrary';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectDarkControlButton as Control, ProjectPrimaryButton as Primary } from '@/components/primitives/ProjectButtons';
import { ProjectPanel } from '@/components/primitives/Surface';
import { Dialog, DialogHeader, DialogTitle, DialogDescription } from '@/components/ui/dialog';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import type { ManagedProject } from '@/repositories/applicationStateRepository.logic';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useProjectCatalog, useProjectUsage } from '@/repositories/discoverRepository';
import { useHostMetrics } from '@/repositories/monitoringRepository';
import { activeJobs, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import { projectAudience, projectStopped, projectLinks, type ProjectUsage, type ProjectTemplate } from '@/types/compose';
import type { AutarkOsJob } from '@/types/jobs';
import { EditProjectDialog } from '../MarketplacePage/ComposeDialog';
import { applicationDeepLinkForManagedApp } from './extensions/ApplicationsPage.deepLinks';
import { AppTotals, projectColor, ProjectReadings } from './ProjectReadings';

function CardStatus({ status, job }: { status?: string; job?: AutarkOsJob }) {
  const queued = job?.status === 'queued';
  const phase = job ? projectJobPhase(job) : status;
  const color = job ? 'text-cyan-200' : status === 'Running' ? 'text-emerald-200' : 'text-slate-300';
  return (
    <span role="status" className={'flex h-4 items-center gap-1.5 text-xs ' + color}>
      {!job ? <span className="size-1.5 rounded-full bg-current" /> : queued ? (
        <Clock3 aria-hidden className="size-3.5 shrink-0" />
      ) : (
        <LoaderCircle aria-hidden className="size-3.5 shrink-0 animate-spin motion-reduce:animate-none" />
      )}
      <span className="shrink-0">{phase}</span>
      {job && !queued && <JobTrack label={phase + ' progress'} />}
    </span>
  );
}

function ProjectCard({
  name,
  app,
  template,
  samples,
  job,
  stale,
}: {
  name: string;
  app?: ManagedProject;
  template?: ProjectTemplate;
  samples?: ProjectUsage[];
  job?: AutarkOsJob;
  stale: boolean;
}) {
  const { mutation, run } = useLifecycleAction();
  const url = app && projectLinks(app).open;
  const manage = app && applicationDeepLinkForManagedApp(app.id);
  const ready = app && !app.activeOperation && !stale && !job && !mutation.isPending;
  const quick = 'relative flex items-center gap-1 rounded-full bg-slate-700/80 px-4 py-2 text-cyan-200 hover:bg-slate-600';
  return (
    <article
      className="project-card relative flex min-w-0 flex-col gap-5 rounded-2xl border border-white/10 p-5"
      style={{ '--project-tone': projectColor(app ?? { id: job?.subjectId ?? name, template: template?.id }) } as CSSProperties}
    >
      <div className="flex items-center gap-3">
        <ProjectIcon template={template} name={name} />
        <div className="min-w-0 flex-1">
          <h2 className="text-lg font-semibold tracking-tight [overflow-wrap:anywhere]">{name}</h2>
          <CardStatus status={app?.activeOperation ?? app?.status} job={job} />
        </div>
        <ChevronRight className="ml-auto size-4 shrink-0 text-slate-300" />
      </div>
      <ProjectReadings project={app} samples={samples} />
      {mutation.error && <p role="alert">{apiErrorMessage(mutation.error)}</p>}
      <div className="mt-auto flex min-h-[3.125rem] items-center justify-between gap-2 border-t border-white/10 pt-3 text-[13px] font-semibold">
        {manage ? (
          <Link
            className="flex items-center gap-2 text-slate-200 after:absolute after:inset-0 after:rounded-2xl hover:text-white"
            aria-label={'Manage ' + name}
            to={manage}
          >
            <Settings2 className="size-4" />
            Manage
          </Link>
        ) : (
          <button className="cursor-pointer text-cyan-200 after:absolute after:inset-0 hover:text-white" onClick={openInstallActivity}>
            View activity
          </button>
        )}
        {ready && manage &&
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
              <Link className={quick} to={accessDeepLinkForManagedApp(app.id)}>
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
  const projects = state.installedProjects;
  const found = state.otherApplications.filter(app => !state.blockedRegistrations.includes(app));
  const focus = params.get('focus')?.replace(/^managed:/, '') ?? params.get('review');
  const selected = projects.find(app => app.id === focus);
  const templates = new Map(catalog.data?.map(t => [t.id, t]));
  const template = templates.get(selected?.template ?? '');
  const active = activeJobs(jobs.data);
  const query = search.trim().toLowerCase();
  // A queued install has an ID before its project appears in the inventory.
  const pending = active
    .filter(job => ['install_app', 'backup_restore'].includes(job.type) &&
      job.subjectId?.startsWith('project-') && !projects.some(app => app.id === job.subjectId))
    .map(job => {
      const template = templates.get(installationTemplate(job) ?? '');
      const name = projectJobName(job) ?? template?.name ?? (job.type === 'backup_restore' ? 'Restored app' : 'New app');
      return { job, template, name };
    });
  const pendingMatches = pending.filter(item => !filter && item.name.toLowerCase().includes(query));
  const matches = projects.filter(
    app =>
      app.name.toLowerCase().includes(query) &&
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
          <Control asChild><Link to="/backups" aria-label="Restore app" title="Restore app"><ArchiveRestore /><span className="hidden sm:inline">Restore app</span></Link></Control>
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
        {!!state.blockedRegistrations.length && (
          <ProjectPanel tone="warning">
            <h2 className="font-semibold">Installations needing review</h2>
            <p className="my-2 text-sm">Autark could not verify these installations. Controls are paused to protect your files.</p>
            {state.blockedRegistrations.map(app => <p key={app.id}>{app.name} · {app.relationshipLabel}</p>)}
            <Link className="underline" to="/diagnostics">Review in Diagnostics</Link>
          </ProjectPanel>
        )}
        {!!found.length && (
          <ProjectPanel tone="warning">
            <h2 className="font-semibold">Found on this server</h2>
            <p className="my-2 text-sm">
              These resources are outside the current Compose library. Their files and containers have been left in place.
            </p>
            {found.map(app => (
              <div key={app.id}>
                <p>{app.name} · {app.relationshipLabel}</p>
                {focus === app.id && <p className="text-sm">{app.relationshipDescription}</p>}
                {app.primaryAction.href === '/diagnostics' && <Link className="underline" to="/diagnostics">Review in Diagnostics</Link>}
              </div>
            ))}
          </ProjectPanel>
        )}
        {!projects.length && !pending.length && !state.blockedRegistrations.length && (
          <ProjectPanel className="grid justify-items-center gap-3 py-12 text-center">
            <AppWindow className="size-10 text-primary" />
            <h2 className="text-xl font-semibold">No apps installed yet</h2>
            <p className="text-muted-foreground">Choose an app in Discover, enter an image or paste a Compose file.</p>
            <Primary asChild>
              <Link to="/discover">Open Discover</Link>
            </Primary>
          </ProjectPanel>
        )}
        {(projects.length > 0 || pending.length > 0) && (
          <>
            {!!projects.length && <AppTotals projects={projects} samples={samples} capacity={metrics.data?.totalMemoryBytes} />}
            <LibraryFilters filters={['Running', 'Stopped', 'Server only']} value={filter} change={setFilter} />
            {!matches.length && !pendingMatches.length && <p>No apps match your search.</p>}
            <div className="grid grid-cols-[repeat(auto-fit,minmax(min(19rem,100%),1fr))] gap-5">
              {pendingMatches.map(item => (
                <ProjectCard key={item.job.subjectId} {...item} stale={stale} />
              ))}
              {matches.map(app => (
                <ProjectCard
                  key={app.id}
                  name={app.name}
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

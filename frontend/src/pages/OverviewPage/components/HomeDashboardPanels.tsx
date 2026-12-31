import { useState } from 'react';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { useProjectCatalog } from '@/repositories/discoverRepository';
import type { ManagedProject } from '@/repositories/applicationStateRepository.logic';
import { projectLinks, type ProjectTemplate, type ProjectView } from '@/types/compose';
import { AppCardName } from '@/components/autark-os/AppCardName';
import { terminalJob } from '@/repositories/jobRepository';
import { useProjectSettings } from '@/contexts/ProjectSettingsContext';
import { LocalizedDateTime } from '@/components/autark-os/LocalizedDateTime';
import type { StorageUsage } from '@/types/system';
import { formatStorageBytes, safeStoragePercent } from '../../StoragePage/StoragePage.presentation';
import { Activity, ArrowUpRight, ChevronRight, HardDrive, ShieldCheck, Store, Wifi } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { useCurrentActivity } from '@/components/autark-os/NotificationCenter';
import { OPEN_ACTIVITY_EVENT } from '@/lib/actionNotifications';
import { FeedbackIcon } from '@/components/autark-os/JobFeedback';
import { actionNotificationFromJob } from '@/lib/actionNotifications.logic';
import { Link } from 'react-router-dom';
import { cn } from '@/lib/utils';
import type { HomeSystemMetric } from '../extensions/OverviewPage.systemStatus';
import { applicationDeepLinkForManagedApp } from '../../ApplicationsPage/extensions/ApplicationsPage.deepLinks';

export function InstalledAppsLauncher({ apps, stale, blocked }: { apps: ManagedProject[]; stale: boolean; blocked: boolean }) {
  const catalog = useProjectCatalog();
  const [expanded, setExpanded] = useState(false);
  const visible = apps.filter(app => !app.hiddenFromHome);
  return (
    <section className="relative z-10" aria-labelledby="home-apps-heading">
      <div className="mb-3 flex items-end justify-between gap-3 px-1">
        <h2 className="m-0 text-xl font-semibold tracking-tight text-white" id="home-apps-heading">
          Your Apps
        </h2>
        {visible.length > 6 && (
          <button
            className="ml-auto mr-4 cursor-pointer text-xs font-medium text-cyan-200 hover:text-white"
            aria-expanded={expanded}
            onClick={() => setExpanded(!expanded)}
          >
            {expanded ? 'Show fewer' : 'Show all (' + visible.length + ')'}
          </button>
        )}
        <Link
          className="inline-flex items-center gap-1 text-xs font-medium text-cyan-200 transition hover:text-white focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-300/70"
          to="/discover"
        >
          Discover apps
          <ArrowUpRight className="size-3.5" />
        </Link>
      </div>
      {visible.length > 0 ? (
        <div className="grid grid-cols-2 gap-3 min-[380px]:grid-cols-3 lg:grid-cols-6" role="list">
          {(expanded ? visible : visible.slice(0, 6)).map(app => (
            <InstalledAppCard app={app} stale={stale} key={app.id} template={catalog.data?.find(item => item.id === app.template)} />
          ))}
        </div>
      ) : (
        blocked ? <Link className="text-sm underline" to="/apps">Review installations in My Apps</Link> : <EmptyAppCard hidden={apps.length > 0} />
      )}
    </section>
  );
}

function InstalledAppCard({ app, stale, template }: { app: ManagedProject; stale: boolean; template?: ProjectTemplate }) {
  const name = app.name;
  const openUrl = !stale && !app.activeOperation ? projectLinks(app).open : null;
  const launchLabel = `${openUrl ? 'Open' : 'Manage'} ${name}`;
  const detailRoute = applicationDeepLinkForManagedApp(app.id, { panel: 'manage' });
  return (
    <div
      role="listitem"
      className="group/app-card relative flex min-w-0 flex-col items-center gap-2 rounded-2xl border border-white/10 bg-linear-to-br from-slate-700/65 to-slate-900 p-3 hover:border-cyan-200/50 sm:py-5"
    >
      <a
        aria-label={launchLabel}
        title={launchLabel}
        className="absolute inset-0 rounded-xl focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-cyan-200"
        href={openUrl || detailRoute}
        rel={openUrl ? 'noreferrer' : undefined}
        target={openUrl ? '_blank' : undefined}
      />
      <ProjectIcon template={template} name={name} />
      <div className="pointer-events-none grid w-full min-w-0 gap-1 text-center [&_button]:pointer-events-auto">
        <AppCardName className="text-sm font-semibold" name={name} />
        <span className={cn('text-xs', !stale && !app.activeOperation && app.status === 'Running' ? 'text-emerald-300' : 'text-slate-300')}>
          <span aria-hidden>● </span>
          {stale ? 'Last known · ' : ''}
          {app.activeOperation ?? app.status}
        </span>
      </div>
    </div>
  );
}

function EmptyAppCard({ hidden }: { hidden: boolean }) {
  return (
    <div className="flex min-h-32 flex-wrap items-center justify-between gap-4 rounded-xl border border-dashed border-cyan-300/25 bg-slate-950/40 px-5 py-4">
      <div className="flex items-center gap-3">
        <div className="grid size-12 place-items-center rounded-xl bg-cyan-400/10 text-cyan-200">
          <Store className="size-5" />
        </div>
        <div>
          <p className="m-0 text-sm font-semibold text-white">{hidden ? 'No apps on Home' : 'No apps installed yet'}</p>
          <p className="m-0 mt-1 text-xs text-slate-400">{hidden ? 'Use Manage in My Apps to show an app here.' : 'Choose an app in Discover to get started.'}</p>
        </div>
      </div>
      <Link
        className="shrink-0 rounded-lg bg-cyan-300 px-3 py-2 text-xs font-bold text-slate-950 transition hover:bg-cyan-200 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-200/80"
        to={hidden ? '/apps' : '/discover'}
      >
        {hidden ? 'My Apps' : 'Open Discover'}
      </Link>
    </div>
  );
}

export function HomeActivity() {
  const { current, active, unavailable, checking } = useCurrentActivity();
  const job = active[0];
  if (checking || (!unavailable && !job && !current)) return null;
  const action = current?.primaryAction;
  const notice = job && actionNotificationFromJob(job);
  const title = unavailable ? 'Activity unavailable' : (notice?.title ?? current?.title);
  const detail = unavailable ? 'Open Activity to try again.' : (notice?.message ?? current?.body);
  return (
    <section aria-label="Home activity" className="library-panel mt-4 flex flex-wrap items-center gap-4 p-4">
      {job && !unavailable ? <FeedbackIcon tone={job.status} /> : <Activity className="size-5 text-cyan-200" />}
      <div className="min-w-0 flex-1 basis-48 break-words">
        <h2 className="text-base font-semibold">{title}</h2>
        {detail && <p className="mt-1 text-sm text-slate-300">{detail}</p>}
      </div>
      {!unavailable && !job && action?.route && !action.disabled ? (
        <Button asChild>
          <Link to={action.route}>{action.label}</Link>
        </Button>
      ) : (
        <Button onClick={() => window.dispatchEvent(new CustomEvent(OPEN_ACTIVITY_EVENT, { detail: { tab: 'now' } }))}>
          {job && !unavailable ? 'View progress' : 'Open Activity'}
        </Button>
      )}
    </section>
  );
}

export function SystemStatusSummary({
  metrics,
  disk,
}: {
  metrics: Record<'access' | 'backups' | 'storage', HomeSystemMetric>;
  disk?: StorageUsage | null;
}) {
  const measured = disk && disk.usableBytes >= 0 && disk.totalBytes > 0;
  const items = [
    { metric: metrics.storage, icon: HardDrive, label: 'Storage', to: '/storage', color: 'bg-cyan-400/10 text-cyan-200' },
    { metric: metrics.access, icon: Wifi, label: 'Access', to: '/access', color: 'bg-violet-400/15 text-violet-200' },
    { metric: metrics.backups, icon: ShieldCheck, label: 'Backups', to: '/backups', color: 'bg-amber-400/10 text-amber-200' },
  ];
  return (
    <section aria-label="System Status">
      <h2 className="mb-3 text-xl font-semibold tracking-tight">Your server</h2>
      <div className="library-panel divide-y divide-white/10 px-4">
        {items.map(({ metric, icon: Icon, label, to, color }) => (
          <Link key={to} to={to} className="flex items-center gap-3 py-4 hover:text-cyan-200">
            <span className={cn('grid size-10 shrink-0 place-items-center rounded-xl', color)}>
              <Icon className="size-5" />
            </span>
            <div className="min-w-0 flex-1">
              <h3 className="font-semibold">{label}</h3>
              {measured && to === '/storage' ? (
                <>
                  <p className="text-sm text-slate-300">
                    {formatStorageBytes(disk.usableBytes)} free of {formatStorageBytes(disk.totalBytes)}
                  </p>
                  <div className="mt-1.5 h-1.5 max-w-60 overflow-hidden rounded-full bg-slate-950">
                    <div className="h-full bg-cyan-300" style={{ width: safeStoragePercent(disk.usedPercent) + '%' }} />
                  </div>
                </>
              ) : (
                <p title={metric.detail} className={cn('text-sm', metric.tone === 'warning' ? 'text-amber-200' : 'text-slate-300')}>
                  {metric.value}
                </p>
              )}
            </div>
            <ChevronRight className="size-4 text-slate-400" />
          </Link>
        ))}
      </div>
    </section>
  );
}

export function RecentActivity({ apps }: { apps: ProjectView[] }) {
  const { jobs } = useCurrentActivity();
  const { settings } = useProjectSettings();
  const catalog = useProjectCatalog();
  const recent = (jobs.data ?? [])
    .filter(terminalJob)
    .sort((a, b) => Date.parse(b.updatedAt) - Date.parse(a.updatedAt))
    .slice(0, 3);
  return (
    <section className="min-w-0">
      <div className="mb-3 flex items-center justify-between">
        <h2 className="text-xl font-semibold tracking-tight">Recent activity</h2>
        <Link to="/activity" className="flex items-center gap-1 text-sm text-cyan-200">
          View all <ChevronRight className="size-4" />
        </Link>
      </div>
      <div className="library-panel divide-y divide-white/10 px-4">
        {jobs.isError ? (
          <p className="py-4 text-sm text-amber-200">Recent activity is unavailable.</p>
        ) : !recent.length ? (
          <p className="py-4 text-sm text-slate-300">{jobs.isPending ? 'Checking recent activity…' : 'No recent jobs yet.'}</p>
        ) : (
          recent.map(job => {
            const app = apps.find(a => a.id === job.subjectId);
            const notice = actionNotificationFromJob(job, app?.name);
            return (
              <Link to="/activity" key={job.jobId} className="flex min-h-20 items-center gap-3 py-3 hover:text-cyan-200">
                {app ? (
                  <ProjectIcon name={app.name} template={catalog.data?.find(t => t.id === app.template)} className="size-10" />
                ) : (
                  <FeedbackIcon tone={notice.severity} />
                )}
                <div className="min-w-0 flex-1 break-words">
                  <p className="font-semibold">{notice.title}</p>
                  {notice.message && <p className="text-sm text-slate-300">{notice.message}</p>}
                </div>
                <LocalizedDateTime
                  className="max-w-20 text-right sm:max-w-28 text-xs text-slate-300"
                  model={{ value: job.updatedAt, timeZone: settings?.timeZone }}
                />
                <ChevronRight className="size-4 shrink-0 text-slate-400" />
              </Link>
            );
          })
        )}
      </div>
    </section>
  );
}

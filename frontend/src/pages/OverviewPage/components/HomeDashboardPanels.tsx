import { appBrowserAccessReason } from '@/lib/appBrowserAccess';
import { AppCardName } from '@/components/autark-os/AppCardName';
import { launcherCardClass } from '@/components/primitives/SemanticVariants';
import { AppBrowserLink } from '@/components/autark-os/AppBrowserLink';
import { Activity, ArrowUpRight, ExternalLink, HardDrive, PackageOpen, Settings, ShieldCheck, Store, Wifi } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { useCurrentActivity } from '@/components/autark-os/NotificationCenter';
import { OPEN_ACTIVITY_EVENT } from '@/lib/actionNotifications';
import { currentJobStepText, jobTypeLabel } from '@/repositories/jobRepository';
import { Link } from 'react-router-dom';
import { cn } from '@/lib/utils';
import type { ApplicationView } from '@/types/applicationState';
import { applicationOpenUrl } from '@/repositories/applicationStateRepository.logic';
import type { HomeSystemMetric } from '../extensions/OverviewPage.systemStatus';
import { managedAppIconUrl } from '../extensions/OverviewPage.appTiles';
import { applicationDeepLinkForManagedApp } from '../../ApplicationsPage/extensions/ApplicationsPage.deepLinks';


export function InstalledAppsLauncher({ apps, stale }: { apps: ApplicationView[]; stale: boolean }) {
  const shortcuts = apps.filter(app => !app.hiddenFromHome).flatMap(app => app.launchers?.length
    ? app.launchers.map(launcher => ({ app, key: launcher.id, name: launcher.name }))
    : [{ app, key: app.appInstanceId || app.id, name: app.name }]);
  return (
    <section className="relative z-10" aria-labelledby="home-apps-heading">
      <div className="mb-3 flex items-end justify-between gap-3 px-1">
        <h2 className="m-0 text-xl font-semibold tracking-tight text-white" id="home-apps-heading">Your Apps</h2>
        <Link className="inline-flex items-center gap-1 text-xs font-medium text-cyan-200 transition hover:text-white focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-300/70" to="/apps">
          View all
          <ArrowUpRight className="size-3.5" />
        </Link>
      </div>
      {shortcuts.length > 0 ? (
        <div className="grid grid-cols-2 gap-2 xl:grid-cols-3" role="list">
          {shortcuts.slice(0, 6).map(({ app, key, name }) => <InstalledAppCard app={app} stale={stale} key={`${app.id}:${key}`} name={name} />)}
        </div>
      ) : apps.length ? (
        <p>All shortcuts are hidden. Choose My Apps to show them again.</p>
      ) : (
        <EmptyAppCard />
      )}
    </section>
  );
}

function InstalledAppCard({ app, stale, name }: { app: ApplicationView; stale: boolean; name: string }) {
  const candidate = stale ? null : applicationOpenUrl(app);
  const openUrl = appBrowserAccessReason(candidate) ? null : candidate;
  const launchLabel = `${openUrl ? 'Open' : 'Manage'} ${name}`;
  const detailRoute = applicationDeepLinkForManagedApp(app.id, { panel: 'manage' });
  const iconUrl = managedAppIconUrl(app.runtime) || app.image;
  const status = appStatus(app.runtime?.state || 'unknown');
  return (
    <div role="listitem" className={cn(launcherCardClass, 'flex min-w-0 flex-col items-center gap-2 bg-slate-900/95 p-3 sm:flex-row sm:gap-3')}>
      <AppBrowserLink
        aria-label={launchLabel}
        title={launchLabel}
        className="absolute inset-0 rounded-xl focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-cyan-200"
        href={openUrl || detailRoute}
        rel={openUrl ? 'noreferrer' : undefined}
        target={openUrl ? '_blank' : undefined}
      />
      <span className="grid size-11 shrink-0 place-items-center rounded-xl bg-slate-200 sm:size-14">
        {iconUrl ? <img className="size-9 object-contain" src={iconUrl} alt="" /> : <PackageOpen className="text-slate-800" />}
      </span>
      <div className="grid w-full min-w-0 gap-1 text-center sm:text-left [&>div]:pointer-events-none [&_button]:pointer-events-auto">
        <AppCardName className="text-sm font-semibold" name={name} />
        <span className="text-xs text-slate-300">{stale ? 'Last known · ' : ''}{status.label}</span>
      </div>
      {openUrl ? <ExternalLink className="hidden size-4 shrink-0 text-cyan-200 sm:block" /> : <Settings className="hidden size-4 shrink-0 text-cyan-200 sm:block" />}
    </div>
  );
}

function EmptyAppCard() {
  return (
    <div className="flex min-h-32 flex-wrap items-center justify-between gap-4 rounded-xl border border-dashed border-cyan-300/25 bg-slate-950/40 px-5 py-4">
      <div className="flex items-center gap-3">
        <div className="grid size-12 place-items-center rounded-xl bg-cyan-400/10 text-cyan-200"><Store className="size-5" /></div>
        <div>
          <p className="m-0 text-sm font-semibold text-white">No apps installed yet</p>
          <p className="m-0 mt-1 text-xs text-slate-400">Discover a verified app to get started.</p>
        </div>
      </div>
      <Link className="shrink-0 rounded-lg bg-cyan-300 px-3 py-2 text-xs font-bold text-slate-950 transition hover:bg-cyan-200 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-200/80" to="/discover">Open Discover</Link>
    </div>
  );
}

export function HomeActivity() {
  const { current, active, unavailable, checking } = useCurrentActivity();
  const job = active[0];
  if (checking || (!unavailable && !job && !current)) return null;
  const action = current?.primaryAction;
  const title = unavailable ? 'Activity unavailable' : job ? jobTypeLabel(job.type) : current?.title;
  const detail = unavailable ? 'Open Activity to try again.' : job
    ? job.status === 'queued' ? 'Queued' : currentJobStepText(job, 'Working')
    : current?.body;
  return (
    <section aria-label="Home activity" className="flex flex-wrap items-center gap-4 rounded-2xl border border-sky-300/20 bg-slate-950/80 p-5">
      <Activity className="size-5 text-cyan-200" />
      <div className="min-w-0 flex-1 basis-48 break-words">
        <h2 className="text-base font-semibold">{title}</h2>
        <p className="mt-1 text-sm text-slate-300">{detail}</p>
      </div>
      {!unavailable && !job && action?.route && !action.disabled ? (
        <Button asChild><Link to={action.route}>{action.label}</Link></Button>
      ) : (
        <Button onClick={() => window.dispatchEvent(new CustomEvent(OPEN_ACTIVITY_EVENT, { detail: { tab: 'now' } }))}>
          {job && !unavailable ? 'View progress' : 'Open Activity'}
        </Button>
      )}
    </section>
  );
}

export function SystemStatusSummary({ metrics }: { metrics: Record<'access' | 'backups' | 'storage', HomeSystemMetric> }) {
  const items = [
    { metric: metrics.storage, icon: HardDrive, label: 'Storage', to: '/storage' },
    { metric: metrics.access, icon: Wifi, label: 'Access', to: '/access' },
    { metric: metrics.backups, icon: ShieldCheck, label: 'Backups', to: '/backups' },
  ];
  return (
    <section className="grid gap-3 sm:grid-cols-3" aria-label="System Status">
      {items.map(({ metric, icon: Icon, label, to }) => (
        <Link className="rounded-xl border border-sky-300/20 bg-slate-950/70 p-4 hover:border-cyan-300/60" key={label} to={to}>
          <h2 className="flex items-center gap-2 text-sm font-semibold"><Icon className="size-4 text-cyan-200" />{label}</h2>
          <p className={cn('mt-2 text-sm', statusToneClass(metric.tone))}>{metric.value}</p>
          <p className="mt-1 text-xs text-slate-400">{metric.detail}</p>
        </Link>
      ))}
    </section>
  );
}

function appStatus(status: string) {
  if (status === 'ready') return { label: 'Running', tone: 'success' as const };
  if (status === 'degraded') return { label: 'Needs attention', tone: 'warning' as const };
  if (status === 'missing') return { label: 'Missing', tone: 'warning' as const };
  if (status === 'starting') return { label: 'Starting', tone: 'info' as const };
  if (status === 'stopped') return { label: 'Stopped', tone: 'neutral' as const };
  return { label: status || 'Unavailable', tone: 'neutral' as const };
}

function statusToneClass(tone: HomeSystemMetric['tone']) {
  if (tone === 'success' || tone === 'teal') return 'text-emerald-200';
  return tone === 'warning' ? 'text-amber-200' : 'text-cyan-200';
}

import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { useProjectCatalog } from '@/repositories/discoverRepository';
import { projectUrl, type ProjectTemplate, type ProjectView } from '@/types/compose';
import { AppCardName } from '@/components/autark-os/AppCardName';
import { launcherCardClass } from '@/components/primitives/SemanticVariants';
import { Activity, ArrowUpRight, ExternalLink, HardDrive, Settings, ShieldCheck, Store, Wifi } from 'lucide-react';
import { Button } from '@/components/ui/button';
import { useCurrentActivity } from '@/components/autark-os/NotificationCenter';
import { OPEN_ACTIVITY_EVENT } from '@/lib/actionNotifications';
import { FeedbackIcon } from '@/components/autark-os/JobFeedback';
import { actionNotificationFromJob } from '@/lib/actionNotifications.logic';
import { Link } from 'react-router-dom';
import { cn } from '@/lib/utils';
import type { HomeSystemMetric } from '../extensions/OverviewPage.systemStatus';
import { applicationDeepLinkForManagedApp } from '../../ApplicationsPage/extensions/ApplicationsPage.deepLinks';


export function InstalledAppsLauncher({ apps, stale }: { apps: ProjectView[]; stale: boolean }) {
  const catalog = useProjectCatalog();
  return (
    <section className="relative z-10" aria-labelledby="home-apps-heading">
      <div className="mb-3 flex items-end justify-between gap-3 px-1">
        <h2 className="m-0 text-xl font-semibold tracking-tight text-white" id="home-apps-heading">Your Apps</h2>
        <Link className="inline-flex items-center gap-1 text-xs font-medium text-cyan-200 transition hover:text-white focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-300/70" to="/apps">
          View all
          <ArrowUpRight className="size-3.5" />
        </Link>
      </div>
      {apps.length > 0 ? (
        <div className="grid grid-cols-2 gap-2 xl:grid-cols-3" role="list">
          {apps.slice(0, 6).map(app => <InstalledAppCard app={app} stale={stale} key={app.id} template={catalog.data?.find(item => item.id === app.template)} />)}
        </div>
      ) : (
        <EmptyAppCard />
      )}
    </section>
  );
}

function InstalledAppCard({ app, stale, template }: { app: ProjectView; stale: boolean; template?: ProjectTemplate }) {
  const name = app.name;
  const openUrl = !stale && app.status === 'Running' ? projectUrl(app) : null;
  const launchLabel = `${openUrl ? 'Open' : 'Manage'} ${name}`;
  const detailRoute = applicationDeepLinkForManagedApp(app.id, { panel: 'manage' });
  return (
    <div role="listitem" className={cn(launcherCardClass, 'flex min-w-0 flex-col items-center gap-2 bg-slate-900/95 p-3 sm:flex-row sm:gap-3')}>
      <a
        aria-label={launchLabel}
        title={launchLabel}
        className="absolute inset-0 rounded-xl focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-cyan-200"
        href={openUrl || detailRoute}
        rel={openUrl ? 'noreferrer' : undefined}
        target={openUrl ? '_blank' : undefined}
      />
      <ProjectIcon template={template} name={name} />
      <div className="grid w-full min-w-0 gap-1 text-center sm:text-left [&>div]:pointer-events-none [&_button]:pointer-events-auto">
        <AppCardName className="text-sm font-semibold" name={name} />
        <span className="text-xs text-slate-300">{stale ? 'Last known · ' : ''}{app.status}</span>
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
          <p className="m-0 mt-1 text-xs text-slate-400">Choose an app in Discover to get started.</p>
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
  const notice = job && actionNotificationFromJob(job);
  const title = unavailable ? 'Activity unavailable' : notice?.title ?? current?.title;
  const detail = unavailable ? 'Open Activity to try again.' : notice?.message ?? current?.body;
  return (
    <section aria-label="Home activity" className="flex flex-wrap items-center gap-4 rounded-2xl border border-sky-300/20 bg-slate-950/80 p-5">
      {job && !unavailable ? <FeedbackIcon tone={job.status} /> : <Activity className="size-5 text-cyan-200" />}
      <div className="min-w-0 flex-1 basis-48 break-words">
        <h2 className="text-base font-semibold">{title}</h2>
        {detail && <p className="mt-1 text-sm text-slate-300">{detail}</p>}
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

function statusToneClass(tone: HomeSystemMetric['tone']) {
  if (tone === 'success' || tone === 'teal') return 'text-emerald-200';
  return tone === 'warning' ? 'text-amber-200' : 'text-cyan-200';
}

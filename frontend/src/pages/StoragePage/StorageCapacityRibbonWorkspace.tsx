import { useAppBackups } from '@/repositories/backupRepository';
import { useMutation } from '@tanstack/react-query';
import { appDrive } from '@/api/appDrive';
import { showActionErrorNotification, showActionNotification } from '@/lib/actionNotifications';
import type { ProjectTemplate } from '@/types/compose';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { useMemo, useRef } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  Archive,
  ArrowUpRight,
  CheckCircle2,
  ChevronRight,
  Copy,
  Database,
  FolderSearch,
  HardDrive,
  PackageOpen,
  ShieldCheck,
} from 'lucide-react';
import type { LucideIcon } from 'lucide-react';
import { RefreshStatus } from '@/components/RefreshStatus';
import { MetadataBadge } from '@/components/autark-os/MetadataBadge';
import { StatusBadge } from '@/components/autark-os/StatusBadge';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { ProjectDarkControlButton, ProjectWarningButton } from '@/components/primitives/ProjectButtons';
import { ProjectInset, Surface } from '@/components/primitives/Surface';
import { semanticStatusVariants, type SemanticStatusTone } from '@/components/primitives/SemanticVariants';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { appRoutes } from '@/appRouteManifest';
import { cn } from '@/lib/utils';
import type { AppStorageUsage, OrphanedStorage, StorageReport, StorageUsage } from '@/types/system';
import {
  aggregateAppStorageTrend,
  capacitySegments,
  formatStorageBytes,
  storageGrowthLabel,
  storagePercentLabel,
  weeklyAppGrowth,
} from './StoragePage.presentation';
import {
  parseStorageWorkspaceRoute,
  storageWorkspaceSearchWithSelection,
  type StorageWorkspaceTab,
} from './StoragePage.detailRoute';

type AppArtwork = { template?: ProjectTemplate; url: string | null };

type StorageCapacityRibbonWorkspaceProps = {
  appArtworkById: Record<string, AppArtwork>;
  copiedPathId: string | null;
  onCopyPath: (value: string, id: string) => void;
  onReviewOrphan: (orphan: OrphanedStorage) => void;
  onRefresh: () => void;
  refreshing: boolean;
  refreshError?: string | null;
  report: StorageReport;
  updatedAt: Date | null;
};

export function StorageCapacityRibbonWorkspace({
  appArtworkById,
  copiedPathId,
  onCopyPath,
  onRefresh,
  onReviewOrphan,
  refreshing,
  refreshError,
  report,
  updatedAt,
}: StorageCapacityRibbonWorkspaceProps) {
  const workspace = useRef<HTMLElement>(null);
  const [searchParams, setSearchParams] = useSearchParams();

  const reconnect = useMutation({
    mutationFn: appDrive.reconnect,
    onSuccess: () => {
      onRefresh();
      showActionNotification({ ok: true, title: 'App drive connected', severity: 'success' }, 'App drive connected');
    },
    onError: error => showActionErrorNotification(error, 'Check the original drive and try again'),
  });

  const route = useMemo(
    () => parseStorageWorkspaceRoute(searchParams, report.apps),
    [report.apps, searchParams],
  );
  const workspaceTab = route.tab;
  const needsAttention = report.recommendations.some(r => r.tone === 'danger' || r.tone === 'warning');
  const selectedApp = report.apps.find((app) => app.appId === route.appId) ?? report.apps[0] ?? null;
  function selectApp(appId: string) {
    if (workspaceTab !== 'apps') {
      const tab = workspace.current?.querySelector<HTMLButtonElement>('[role="tab"][data-app-tab]');
      tab?.focus({ preventScroll: true });
      tab?.scrollIntoView({ block: 'nearest' });
    }
    updateRoute({ appId, tab: 'apps' });
  }

  function selectTab(tab: StorageWorkspaceTab) {
    updateRoute({ appId: tab === 'apps' ? selectedApp?.appId ?? null : null, tab });
  }

  function updateRoute(selection: { appId: string | null; tab: StorageWorkspaceTab }) {
    setSearchParams(storageWorkspaceSearchWithSelection(searchParams, selection), { replace: true });
  }

  return (
    <section ref={workspace} className="flex min-w-0 flex-col gap-5">
      <header className="library-heading">
        <h1>Storage</h1>
        <RefreshStatus error={refreshError} intervalLabel="Updates every 30s" onRefresh={onRefresh} refreshing={refreshing} updatedAt={updatedAt} />
      </header>
      <CapacityReadout report={report} />
      {report.appDriveConnected === false && (
        <p role="alert" className="text-sm text-amber-100">
          Reconnect the original drive for older apps. {report.appDriveLabel}
          <ProjectDarkControlButton disabled={reconnect.isPending} onClick={() => reconnect.mutate()} size="sm">Check reconnected drive</ProjectDarkControlButton>
        </p>
      )}

      <Tabs className="min-h-0 flex-1 gap-0" onValueChange={(value) => selectTab(value as StorageWorkspaceTab)} value={workspaceTab}>
        <TabsList aria-label="Storage sections" className="library-tabs">
          <TabsTrigger value="overview">Overview</TabsTrigger>
          <TabsTrigger data-app-tab value="apps">App data</TabsTrigger>
          <TabsTrigger value="backups">Backups</TabsTrigger>
          <TabsTrigger value="cleanup">Cleanup</TabsTrigger>
          <TabsTrigger value="advanced">Technical details</TabsTrigger>
        </TabsList>

        <TabsContent className="mt-5 space-y-5" value="overview">
          {needsAttention &&
            <AttentionPanel onOpenCleanup={() => selectTab('cleanup')} report={report} />}
          <SpaceDriversPanel appArtworkById={appArtworkById} apps={report.apps} onSelectApp={selectApp} />
          <GrowthPanel apps={report.apps} status={report.status} weeklyGrowthBytes={weeklyAppGrowth(report)} />
          {!needsAttention &&
            <AttentionPanel onOpenCleanup={() => selectTab('cleanup')} report={report} />}
        </TabsContent>

        <TabsContent className="mt-5" value="apps">
          <AppDataWorkspace
            appArtworkById={appArtworkById}
            apps={report.apps}
            copiedPathId={copiedPathId}
            onCopyPath={onCopyPath}
            onSelectApp={selectApp}
            selectedApp={selectedApp}
            selectedAppId={route.appId ?? selectedApp?.appId ?? null}
          />
        </TabsContent>

        <TabsContent className="mt-5" value="backups">
          <BackupWorkspace />
        </TabsContent>

        <TabsContent className="mt-5" value="cleanup">
          <CleanupWorkspace onReviewOrphan={onReviewOrphan} orphans={report.orphanedData} />
        </TabsContent>

        <TabsContent className="mt-5" value="advanced">
          <AdvancedStorageWorkspace report={report} />
        </TabsContent>
      </Tabs>
    </section>
  );
}

function CapacityReadout({ report }: { report: StorageReport }) {
  const segments = capacitySegments(report);
  const disk = report.dockerDisk;
  const measured = disk.totalBytes > 0 && segments.length > 0;
  return (
    <section className="library-panel bg-linear-to-br from-cyan-800/25 to-slate-900/30 p-5 sm:p-6">
      <div className="flex flex-wrap items-center gap-3">
        <HardDrive aria-hidden className="hidden size-11 rounded-xl bg-cyan-300/10 p-2.5 text-cyan-200 sm:block" />
        <div className="mr-auto">
          <p className="text-sm text-slate-300">Docker drive</p>
          <h2 className="text-2xl font-semibold tracking-tight sm:text-3xl">
            {measured ? <>{formatStorageBytes(disk.usableBytes)} free <span className="text-lg font-medium text-slate-300">of {formatStorageBytes(disk.totalBytes)}</span></> : 'Space unavailable'}
          </h2>
        </div>
        {measured && <span className="text-sm font-medium">{storagePercentLabel(disk.usedPercent)} used</span>}
      </div>
      {measured && <>
        <div className="my-4 flex h-5 gap-0.5 overflow-hidden rounded-full" role="img" aria-label={`Storage capacity: ${storagePercentLabel(disk.usedPercent)} used`}>
          {segments.map(segment => <span className={capacitySegmentClass(segment.tone)} key={segment.tone}
            style={{ width: (segment.bytes / disk.totalBytes) * 100 + '%' }}
            title={segment.label + ': ' + formatStorageBytes(segment.bytes)} />)}
        </div>
        <div className="flex flex-wrap gap-x-6 gap-y-2 text-sm text-slate-300">
          {segments.map(segment => <span key={segment.tone} className="flex items-center gap-2">
            <span className={cn('size-2.5 rounded-sm', capacitySegmentClass(segment.tone))} />
            {segment.label} <strong className="font-semibold text-white">{formatStorageBytes(segment.bytes)}</strong>
          </span>)}
        </div>
      </>}
      {report.projectsStale && <p role="alert" className="mt-3 text-sm text-amber-200">App inventory is out of date. Check Docker and refresh.</p>}
      {(!measured || report.status !== 'healthy') && <p className="mt-3 text-sm text-slate-200">{report.headline} · {report.summary}</p>}
    </section>
  );
}

function capacitySegmentClass(tone: 'apps' | 'free' | 'other') {
  if (tone === 'apps') return 'bg-teal-300';
  if (tone === 'free') return 'bg-slate-600';
  return 'bg-violet-400';
}

function GrowthPanel({ apps, status, weeklyGrowthBytes }: { apps: AppStorageUsage[]; status: string; weeklyGrowthBytes: number }) {
  const trend = useMemo(() => aggregateAppStorageTrend(apps), [apps]);
  const largestChange = apps.reduce<AppStorageUsage | null>((largest, app) => !largest || app.sevenDayGrowthBytes > largest.sevenDayGrowthBytes ? app : largest, null);
  const watching = status === 'warning' || status === 'critical' || weeklyGrowthBytes > 0;
  return (
    <Surface className="flex min-h-0 flex-col border-sky-300/20 bg-slate-900 p-4" tone="panel">
      <div className="flex items-start justify-between gap-3">
        <div>
          <p className="text-sm font-semibold text-white">Weekly growth</p>
          <p className="mt-1 text-xs text-sky-100/60">{growthSummary(apps.length, weeklyGrowthBytes)}</p>
        </div>
        <StatusBadge tone={watching ? 'warning' : 'success'}>{watching ? 'Watching' : 'Stable'}</StatusBadge>
      </div>
      <StorageTrendChart trend={trend} />
      <div className="mt-3 grid grid-cols-3 gap-2">
        <InlineMetric label="Largest change" value={largestChange?.appName || 'No app data'} />
        <InlineMetric label="This week" value={signedBytes(weeklyGrowthBytes)} />
        <InlineMetric label="Recent samples" value={trend.length ? String(trend.length) : 'Waiting'} />
      </div>
    </Surface>
  );
}

function StorageTrendChart({ emphasizeChanges = false, trend }: { emphasizeChanges?: boolean; trend: Array<{ sampledAt: string; usedBytes: number }> }) {
  if (trend.length < 2) {
    return <div className="mt-4 grid h-28 place-items-center rounded-xl border border-dashed border-sky-300/20 bg-slate-950/25 px-4 text-center text-xs text-sky-100/60">Recent growth will appear after a few storage checks.</div>;
  }

  const lowest = Math.min(...trend.map((point) => point.usedBytes));
  const highest = Math.max(...trend.map((point) => point.usedBytes), 1);
  const range = highest - lowest;
  return (
    <div className="mt-4 flex h-28 items-end gap-2 rounded-xl border border-sky-300/15 bg-slate-950/30 px-3 pb-3 pt-2" aria-label={emphasizeChanges ? 'Recent app storage change, scaled to the app’s recent range' : 'Recent app storage samples'}>
      {trend.map((point, index) => (
        <div className="flex h-full flex-1 flex-col justify-end" key={point.sampledAt} title={`${formatStorageBytes(point.usedBytes)} at ${new Date(point.sampledAt).toLocaleString()}`}>
          <span className={cn('rounded-t bg-cyan-300/70', index === trend.length - 1 && 'bg-amber-300')} style={{ height: `${storageTrendBarHeight(point.usedBytes, highest, lowest, range, emphasizeChanges)}%` }} />
        </div>
      ))}
    </div>
  );
}

function storageTrendBarHeight(value: number, highest: number, lowest: number, range: number, emphasizeChanges: boolean) {
  if (!emphasizeChanges) return Math.max(24, (value / highest) * 100);
  if (range === 0) return 72;
  return 36 + ((value - lowest) / range) * 64;
}

function InlineMetric({ label, value }: { label: string; value: string }) {
  return (
    <ProjectInset className="min-w-0 border-sky-300/15 bg-slate-950/25 px-3 py-2">
      <p className="truncate text-[0.68rem] text-slate-400">{label}</p>
      <p className="mt-1 truncate text-sm font-semibold text-white" title={value}>{value}</p>
    </ProjectInset>
  );
}

function SpaceDriversPanel({ appArtworkById, apps, onSelectApp }: {
  appArtworkById: Record<string, AppArtwork>;
  apps: AppStorageUsage[];
  onSelectApp: (appId: string) => void;
}) {
  const measuredBytes = apps.reduce((total, app) => total + Math.max(0, app.usedBytes), 0);
  return (
    <section>
      <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-xl font-semibold tracking-tight">Saved folders</h2>
        <details className="group text-sm text-slate-300 open:basis-full">
          <summary className="cursor-pointer text-cyan-200">How sizes work</summary>
          <p className="mt-2">Bars compare measured app folders. Only Docker volumes count toward saved folders in the drive bar. Other data includes images and system files.</p>
        </details>
      </div>
      <div className="library-panel divide-y divide-white/10 px-4">
        {apps.length ? apps.map(app => (
          <button className="flex w-full items-center gap-3 py-3.5 text-left hover:text-cyan-200" key={app.appId} onClick={() => onSelectApp(app.appId)} type="button">
            <StorageAppIcon app={app} artwork={appArtworkById[app.appId]} className="size-10" />
            <span className="min-w-0 flex-1">
              <span className="block break-words font-semibold">{app.appName}</span>
              <span className="block text-sm text-slate-300">{formatStorageBytes(app.usedBytes)}{!app.volumes && ' · Legacy'}</span>
            </span>
            {app.usedBytes >= 0 && measuredBytes > 0 && <span className="h-2 w-1/4 overflow-hidden rounded-full bg-slate-950/70">
              <span className="block h-full rounded-full bg-cyan-300" style={{width: app.usedBytes / measuredBytes * 100 + '%'}} />
            </span>}
            <ChevronRight aria-hidden className="size-4 text-slate-400" />
          </button>
        )) : <p className="py-5 text-sm text-slate-300">Installed app storage will appear here.</p>}
      </div>
    </section>
  );
}

function AttentionPanel({ onOpenCleanup, report }: { onOpenCleanup: () => void; report: StorageReport }) {
  return (
    <Surface className="self-start p-4" tone="panel">
      <h2 className="text-sm font-semibold text-white">Storage recommendations</h2>
      <div className="mt-3 grid gap-2">
        {report.recommendations.length ? report.recommendations.map((recommendation) => <RecommendationRow key={recommendation.id} recommendation={recommendation} />) : <p className="text-sm text-muted-foreground">No recommendations reported.</p>}
      </div>
      <ProjectDarkControlButton className="mt-4 w-full" onClick={onOpenCleanup} type="button">Open cleanup workspace <ChevronRight aria-hidden="true" className="size-3.5" /></ProjectDarkControlButton>
    </Surface>
  );
}

function AppDataWorkspace({
  appArtworkById,
  apps,
  copiedPathId,
  onCopyPath,
  onSelectApp,
  selectedApp,
  selectedAppId,
}: {
  appArtworkById: Record<string, AppArtwork>;
  apps: AppStorageUsage[];
  copiedPathId: string | null;
  onCopyPath: (value: string, id: string) => void;
  onSelectApp: (appId: string) => void;
  selectedApp: AppStorageUsage | null;
  selectedAppId: string | null;

}) {
  return (
    <section className="grid min-h-full gap-3 lg:grid-cols-[minmax(15rem,0.55fr)_minmax(0,1.45fr)]">
      <Surface className="min-w-0 max-h-64 overflow-y-auto p-3 lg:max-h-[60vh]" tone="inset">
        <div className="flex items-center justify-between gap-3 px-1">
          <div><p className="text-sm font-semibold text-white">App data</p><p className="mt-1 text-xs text-sky-100/60">Choose an app to inspect its storage.</p></div>
          <PackageOpen aria-hidden="true" className="size-4 text-cyan-200" />
        </div>
        <div className="mt-3 grid gap-2">
          {apps.length
            ? apps.map((app) => <StorageAppSelectorRow active={app.appId === selectedAppId} app={app} artwork={appArtworkById[app.appId]} key={app.appId} onClick={() => onSelectApp(app.appId)} />)
            : <ProjectInset className="border-sky-300/15 bg-slate-950/25 text-sm text-slate-400">Installed app storage will appear here after apps are installed.</ProjectInset>}
        </div>
      </Surface>

      <Surface className="min-h-0 p-4" tone="panel">
        {!selectedApp ? (
          <div className="grid h-full min-h-56 place-items-center text-center"><div><PackageOpen aria-hidden="true" className="mx-auto size-5 text-sky-100/50" /><p className="mt-3 text-sm font-semibold text-white">No app storage yet</p><p className="mt-1 text-xs text-sky-100/60">Installed apps will appear here when they report storage use.</p></div></div>
        ) : (
          <div className="flex min-h-full flex-col">
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div className="flex min-w-0 items-center gap-3">
                <StorageAppIcon app={selectedApp} className="size-10 rounded-xl" artwork={appArtworkById[selectedApp.appId]} />
                <div className="min-w-0"><p className="break-words text-base font-semibold text-white">{selectedApp.appName}</p><p className="mt-0.5 text-xs text-sky-100/60">Managed app storage</p></div>
              </div>
              <MetadataBadge>{selectedApp.status}</MetadataBadge>
            </div>
            <div className="mt-4 grid gap-2 sm:grid-cols-3">
              <DetailFact label="Current use" value={formatStorageBytes(selectedApp.usedBytes)} />
              <DetailFact label="7-day change" value={storageGrowthLabel(selectedApp)} />
              <DetailFact label="Storage" value={selectedApp.volumes ? 'Docker volumes' : 'Legacy app folder'} />
            </div>
            <StorageTrendChart emphasizeChanges trend={selectedApp.trend} />
            {selectedApp.volumes ? (
              <div className="mt-3 grid gap-2">
                <DetailFact label="Saved folders" value={selectedApp.volumes.join(', ') || 'No saved folders'} />
                <Link className="text-sm text-cyan-200 underline" to={appRoutes.apps + '?focus=' + encodeURIComponent(selectedApp.appId)}>Manage in My Apps</Link>
              </div>
            ) : (
              <details className="mt-3"><summary className="cursor-pointer text-sm text-muted-foreground">Technical details</summary><div className="mt-3 flex items-center gap-2"><p className="min-w-0 flex-1 select-text break-all font-mono text-xs text-slate-300" title={selectedApp.path}>{selectedApp.path}</p><ProjectDarkControlButton className="shrink-0" onClick={() => onCopyPath(selectedApp.path, selectedApp.appId)} size="sm" type="button">{copiedPathId === selectedApp.appId ? <CheckCircle2 aria-hidden="true" className="size-3.5" /> : <Copy aria-hidden="true" className="size-3.5" />}{copiedPathId === selectedApp.appId ? 'Copied' : 'Copy path'}</ProjectDarkControlButton></div></details>
            )}
          </div>
        )}
      </Surface>
    </section>
  );
}

function StorageAppSelectorRow({ active, app, artwork, onClick }: { active: boolean; app: AppStorageUsage; artwork: AppArtwork; onClick: () => void }) {
  return <button aria-pressed={active} className={cn('flex w-full min-w-0 items-center gap-2.5 rounded-lg border px-2.5 py-2 text-left transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-300/60', active ? 'border-cyan-300/40 bg-cyan-400/10' : 'border-sky-300/15 bg-slate-950/25 hover:border-cyan-300/30 hover:bg-slate-800')} onClick={onClick} type="button"><StorageAppIcon app={app} artwork={artwork} /><span className="min-w-0 flex-1"><span className="block truncate text-sm font-medium text-white">{app.appName}</span><span className="mt-0.5 block truncate text-xs text-sky-100/60">{app.status}</span></span><span className="shrink-0 text-right"><span className="block text-xs font-semibold text-white">{formatStorageBytes(app.usedBytes)}</span><span className={cn('block text-[0.68rem]', app.sevenDayGrowthBytes > 0 ? 'text-amber-200' : 'text-sky-100/60')}>{storageGrowthLabel(app)}</span></span></button>;
}

function BackupWorkspace() {
  const copies = useAppBackups();
  return (
    <Surface className="p-4" tone="inset">
      <WorkspaceHeading description="Each backup keeps a separate copy of an app’s settings, keys and saved folders on your backup drive." icon={Archive} title="App backups" />
      <p className="mt-3 text-sm">{copies.isError ? 'Backup sizes unavailable' : copies.data ? formatStorageBytes(copies.data.entries.reduce((sum, copy) => sum + copy.bytes, 0)) + ' in available backups' : 'Checking backups…'}</p>
      <Link className="mt-4 inline-flex items-center gap-1.5 text-sm font-semibold text-cyan-200 hover:text-cyan-100" to={appRoutes.backups}>Open Backups <ArrowUpRight aria-hidden="true" className="size-3.5" /></Link>
    </Surface>
  );
}

function CleanupWorkspace({ onReviewOrphan, orphans }: { onReviewOrphan: (orphan: OrphanedStorage) => void; orphans: OrphanedStorage[] }) {
  return (
    <section className="grid min-h-full gap-3 xl:grid-cols-[minmax(0,1.35fr)_minmax(17rem,0.65fr)]">
      <Surface className="p-4" tone="inset">
        <WorkspaceHeading description="Review unused folders before archiving their declared app data and removing them." icon={FolderSearch} title="Unused data" />
        <div className="mt-4 grid gap-2">{orphans.length ? orphans.map((orphan) => <DetailedOrphanRow key={orphan.path} onReview={() => onReviewOrphan(orphan)} orphan={orphan} />) : <ProjectInset className="border-emerald-300/20 bg-emerald-400/5 text-sm text-emerald-100/75">Autark-OS did not find unused app data.</ProjectInset>}</div>
      </Surface>
      <Surface className="p-4" tone="panel"><WorkspaceHeading description="Archives require manual recovery; they are not Backups restore points." icon={ShieldCheck} title="Cleanup steps" /><div className="mt-4 grid gap-2"><DetailFact label="1" value="Review and confirm" /><DetailFact label="2" value="Archive declared app data" /><DetailFact label="3" value="Remove unused folder" /></div></Surface>
    </section>
  );
}

function AdvancedStorageWorkspace({ report }: { report: StorageReport }) {
  return <section className="min-h-full"><Surface className="p-4" tone="inset"><WorkspaceHeading description="Exact paths and filesystem totals for troubleshooting." icon={Database} title="Advanced filesystem details" /><div className="mt-4 grid gap-2">{[report.dockerDisk, report.hostDisk, report.runtimeDisk, { ...report.backupStorage, label: "Backup folder" }].map((usage) => <UsageDetail key={usage.label} usage={usage} />)}</div></Surface></section>;
}

function WorkspaceHeading({ description, icon: Icon, title }: { description: string; icon: LucideIcon; title: string }) {
  return <div className="flex items-start gap-2"><span className="grid size-7 shrink-0 place-items-center rounded-lg border border-cyan-300/15 bg-cyan-400/10 text-cyan-200"><Icon aria-hidden="true" className="size-3.5" /></span><div><h2 className="text-sm font-semibold text-white">{title}</h2><p className="mt-0.5 text-xs leading-5 text-slate-400">{description}</p></div></div>;
}

function StorageAppIcon({ app, className, artwork }: { app: AppStorageUsage; className?: string; artwork: AppArtwork }) {
  const { template, url } = artwork;
  return template ? <ProjectIcon name={app.appName} template={template} className={cn('size-8',className)} />
    : <span className={cn('relative grid size-8 shrink-0 place-items-center overflow-hidden rounded-xl bg-cyan-400/10 text-cyan-200',className)}>
        <PackageOpen aria-hidden className="size-4" />
        {url && <img alt="" className="absolute inset-0 size-full bg-slate-100 object-contain p-1" onError={event => {event.currentTarget.hidden = true}} src={url} />}
      </span>;
}

function DetailFact({ label, value }: { label: string; value: string }) {
  return <ProjectInset className="border-sky-300/15 bg-slate-950/25 px-3 py-2"><p className="text-[0.68rem] text-slate-400">{label}</p><p className="mt-1 break-words text-xs font-semibold text-white">{value}</p></ProjectInset>;
}

function RecommendationRow({ recommendation }: { recommendation: StorageReport['recommendations'][number] }) {
  const tone = recommendation.tone === 'danger' ? 'danger' : recommendation.tone === 'warning' ? 'warning' : recommendation.tone === 'success' ? 'success' : 'neutral';
  return <div className={cn('rounded-lg p-3', semanticStatusVariants({ tone }))}><p className="text-sm font-semibold text-white">{recommendation.title}</p><p className="mt-1 text-xs leading-5 text-current/80">{recommendation.message}</p></div>;
}

function DetailedOrphanRow({ onReview, orphan }: { onReview: () => void; orphan: OrphanedStorage }) {
  return (
    <div className="rounded-xl border border-amber-300/25 bg-amber-400/5 p-3 text-amber-100">
      <div className="flex items-start justify-between gap-3"><div className="min-w-0"><p className="font-semibold text-white">{orphan.name}</p><p className="mt-1 text-xs text-amber-100/75">Not tied to an installed app · {formatStorageBytes(orphan.usedBytes)}</p>{!orphan.cleanupAllowed && <p className="mt-2 text-xs leading-5 text-amber-100">Cleanup blocked: {orphan.cleanupBlockedReason}</p>}<details className="mt-2"><summary className="cursor-pointer text-sm text-muted-foreground">Technical details</summary><p className="mt-2 select-text break-all font-mono text-xs text-amber-100/85">{orphan.path}</p></details></div><DisabledAction disabled={!orphan.cleanupAllowed} reason={orphan.cleanupBlockedReason || 'Autark-OS cannot prove this folder is safe to clean up.'}><ProjectWarningButton className="shrink-0" disabled={!orphan.cleanupAllowed} onClick={onReview} size="sm" type="button">Review</ProjectWarningButton></DisabledAction></div>
    </div>
  );
}

function UsageDetail({ usage }: { usage: StorageUsage }) {
  return (
    <ProjectInset className="border-sky-300/15 bg-slate-950/25 px-3 py-3">
      <div className="flex items-center justify-between gap-3"><div><p className="text-sm font-semibold text-white">{usage.label}</p><p className="mt-1 select-text truncate font-mono text-xs text-slate-400" title={usage.path}>{usage.path}</p></div><StatusBadge tone={usageTone(usage.usedPercent)}>{storagePercentLabel(usage.usedPercent)}</StatusBadge></div>
      <div className="mt-3 grid grid-cols-3 gap-2 text-xs"><DetailFact label="Used" value={formatStorageBytes(usage.usedBytes)} /><DetailFact label="Free" value={formatStorageBytes(usage.usableBytes)} /><DetailFact label="Total" value={formatStorageBytes(usage.totalBytes)} /></div>
    </ProjectInset>
  );
}

function growthSummary(appCount: number, weeklyGrowthBytes: number) {
  if (!appCount) return 'No managed app storage is reporting yet.';
  if (weeklyGrowthBytes === 0) return 'No meaningful change across managed app storage.';
  return `${signedBytes(weeklyGrowthBytes)} across managed app storage.`;
}

function signedBytes(value: number) {
  if (value === 0) return 'No change';
  return `${value > 0 ? '+' : '-'}${formatStorageBytes(Math.abs(value))}`;
}

function usageTone(value: number): SemanticStatusTone {
  if (!Number.isFinite(value) || value < 0) return 'neutral';
  if (value >= 90) return 'danger';
  if (value >= 75) return 'warning';
  return 'success';
}

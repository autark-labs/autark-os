import { useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  ArrowDown, ArrowUp, CalendarClock, ChevronRight, Folder, FolderOpen, HardDrive, History, Info, Layers, LayoutGrid, List,
  Plus, RefreshCw, Search, Trash2, X,
} from 'lucide-react';
import { apiErrorMessage } from '@/api/httpClient';
import { ContextChip } from '@/components/autark-os/ContextChip';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { PageLoadingState } from '@/components/autark-os/PageLoadingState';
import { backupNotice } from '@/components/autark-os/ProjectBackup';
import { ProjectDialogBody, ProjectDialogContent } from '@/components/autark-os/ProjectDialogContent';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectPrimaryButton as Primary } from '@/components/primitives/ProjectButtons';
import { Button } from '@/components/ui/button';
import { Dialog, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { formatLocalizedDateTime } from '@/lib/dateTime';
import { cn } from '@/lib/utils';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useAppBackups, useBackupAction, useBackupSchedule } from '@/repositories/backupRepository';
import { useProjectCatalog } from '@/repositories/discoverRepository';
import { activeJobs, JOB_FAMILIES, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import type { AppBackup, BackupAction } from '@/types/backup';
import { projectStopped, type ProjectView } from '@/types/compose';
import { applicationDeepLinkForManagedApp } from '../ApplicationsPage/extensions/ApplicationsPage.deepLinks';
import { formatStorageBytes as size } from '../StoragePage/StoragePage.presentation';
import { backupFolders, folderEntries, type AppFolder, type Entry, type SortKey } from './BackupsPage.logic';
import { BackupScheduleDialog } from './BackupScheduleDialog';
import { CompleteBackupsDialog } from './CompleteBackupsDialog';
import './backups.css';

type Panel =
  | { kind: 'choose' | 'help' }
  | { kind: 'details'; entry: Entry }
  | { kind: 'restore' | 'replace' | 'delete'; copy: AppBackup }
  | { kind: 'create'; app: ProjectView };

function fullDate(copy: AppBackup) {
  return new Date(copy.created).toLocaleString();
}

function BackupDetails({ entry: { folder, copy }, onAction, show, disabled, drive, writeWarning }: {
  entry: Entry; onAction: (action: BackupAction) => void; show: (panel: Panel) => void; disabled: boolean; drive: string; writeWarning?: string | null;
}) {
  const { app } = folder;
  return <>
    {copy ? <>
      {copy.setId && <p className="text-sm">Part of a complete backup</p>}
      <dl className="divide-y divide-current/10 text-xs">
        <div><dt>Created</dt><dd>{fullDate(copy)}</dd></div>
        <div><dt>Size</dt><dd>{size(copy.bytes)}</dd></div>
        <div><dt>Location</dt><dd>{drive}</dd></div>
      </dl>
      {app && writeWarning && <p className="text-sm">Replacing an app needs room for a safety copy. Check the backup drive.</p>}
      {app && <Primary disabled={disabled || !!writeWarning} onClick={() => show({ kind: 'replace', copy })}><History />Restore app</Primary>}
      <Button className={app ? '' : 'project-primary'} variant={app ? 'outline' : 'default'}
        disabled={disabled} onClick={() => show({ kind: 'restore', copy })}>Restore as new app</Button>
      <button disabled={disabled} className="flex items-center justify-center gap-2 py-2 text-sm font-medium text-rose-300 disabled:opacity-50"
        onClick={() => show({ kind: 'delete', copy })}><Trash2 className="size-4" />Delete backup</button>
    </> : app && <>
      <p className="text-sm">Save this app’s settings, keys and data folders on the backup drive.</p>
      <p className="rounded-xl bg-sky-400/10 p-3 text-[13px]">{writeWarning || backupNotice(app)}</p>
      <Primary disabled={disabled || !!writeWarning} onClick={() => onAction({ kind: 'create', projectId: app.id })}><Plus />Back up {app.name}</Primary>
    </>}
    {app && <Link to={applicationDeepLinkForManagedApp(app.id)} className="text-center text-sm font-semibold text-cyan-200">Manage app</Link>}
  </>;
}

export default function BackupsPage() {
  const state = useApplicationStateRepository();
  const backups = useAppBackups();
  const schedule = useBackupSchedule();
  const [complete, setComplete] = useState(false);
  const [scheduling, setScheduling] = useState(false);
  const writeWarning = schedule.data?.warning;
  const drive = schedule.data?.location ?? 'This server';
  const catalog = useProjectCatalog();
  const jobs = useAutarkOsJobsQuery();
  const mutation = useBackupAction();
  const [params, setParams] = useSearchParams();
  const [grid, setGrid] = useState(false);
  const [browse, setBrowse] = useState(false);
  const [query, setQuery] = useState('');
  const [sort, setSort] = useState<SortKey>('Created');
  const [descending, setDescending] = useState(true);
  const opener = useRef<HTMLElement | null>(null);
  const [panel, setPanel] = useState<Panel>();
  const [selected, select] = useState<string>();
  const apps = state.installedProjects;
  const copies = backups.data?.entries ?? [];
  const unavailable = backups.data?.unavailable ?? 0;
  const folders = backupFolders(apps, copies);
  const missing = folders.filter(folder => !folder.copies.length);
  const location = params.get('app') ?? '';
  const current = folders.find(folder => folder.id === location);
  const locationName = current?.name ?? (location === 'missing' ? 'No backup' : drive);
  const entries = folderEntries(folders, current?.id ?? (location === 'missing' ? location : ''), query, sort, descending);
  const selection = entries.find(row => row.id === selected) ?? entries[0];
  const active = activeJobs(jobs.data);
  const running = active.find(job => [...JOB_FAMILIES.backup, 'storage_cleanup', 'app_drive'].includes(job.type));
  const stale = !state.freshness.hasUsableData || state.freshness.phase === 'stale' || backups.isError || jobs.isError;
  const busy = stale || jobs.isPending || mutation.isPending || !!running;
  const blocked = (folder: AppFolder) => busy || active.some(job => job.subjectId === folder.id);
  const templates = new Map(catalog.data?.map(t => [t.id, t]));
  const icon = (folder: AppFolder, className: string) =>
    <ProjectIcon template={templates.get(folder.app?.template ?? '')} name={folder.name} className={className} />;
  const refresh = () => {
    void state.refresh().catch(() => {});
    void backups.refetch();
    void schedule.refetch();
    void jobs.refetch();
  };

  function openFolder(id: string) {
    setParams(id ? { app: id } : {});
    setBrowse(false);
    select(undefined);
    setQuery('');
  }

  function show(next?: Panel) {
    if (!panel && document.activeElement instanceof HTMLElement) opener.current = document.activeElement;
    mutation.reset();
    setPanel(next);
  }

  function execute(action: BackupAction) {
    mutation.mutate(action, {
      onSuccess: () => {
        setPanel(undefined);
        if (action.kind === 'delete' && current?.copies.length === 1 && !current.app) openFolder('');
        if (action.kind === 'create') {
          openFolder(action.projectId);
          setSort('Created');
          setDescending(true);
        }
      },
    });
  }

  function inspect(entry: Entry) {
    select(entry.id);
    if (window.matchMedia('(max-width: 767px)').matches) show({ kind: 'details', entry });
  }

  const failed = mutation.error && <p role="alert" className="text-sm">{apiErrorMessage(mutation.error)}</p>;
  const details = (entry: Entry) => <BackupDetails entry={entry} show={show} drive={drive} writeWarning={writeWarning} onAction={execute} disabled={blocked(entry.folder)} />;
  const files = entries.flatMap(row => row.copy ?? []);
  const total = files.reduce((bytes, copy) => bytes + copy.bytes, 0);
  const appCount = apps.length - missing.length;
  const panelCopy = panel && 'copy' in panel ? panel.copy : undefined;
  const displayedCopy = panel?.kind === 'details' ? panel.entry.copy : panelCopy;
  const copyUnavailable = displayedCopy && !copies.some(copy => copy.id === displayedCopy.id);
  const panelFolder = panelCopy && folders.find(folder => folder.id === panelCopy.projectId);
  const panelApp = panelFolder?.app;
  const scope = panel?.kind === 'create' ? panel.app.id : panelCopy?.projectId;
  const actionDisabled = busy || copyUnavailable || (!!writeWarning && (panel?.kind === 'replace' || panel?.kind === 'create')) || active.some(job => job.subjectId === scope);

  const scheduled = jobs.data?.filter(job => job.steps[0]?.id === 'scheduled-backup') ?? [];
  const scheduleControl = <>
    <Button variant="outline" disabled={schedule.isPending}
      onClick={() => schedule.isError ? void schedule.refetch() : setScheduling(true)}>
      <CalendarClock />{schedule.isError ? 'Retry schedule' : 'Schedule'}
    </Button>
    {scheduling && schedule.data && <BackupScheduleDialog folders={folders} schedule={schedule.data}
      recent={scheduled} close={() => setScheduling(false)} />}
  </>;
  const next = schedule.data?.nextRun;
  if (backups.isPending || state.freshness.phase === 'checking') return <PageShell className="library-page">
    <PageLoadingState model={{ title: 'Checking backups', description: 'Reading saved copies.' }} />
  </PageShell>;
  if (!backups.data) return <PageShell className="library-page">
    <PageLoadError model={{ title: 'Backups unavailable', message: schedule.data?.warning || apiErrorMessage(backups.error) }} onRetry={refresh} />
    {scheduleControl}
  </PageShell>;

  return <PageShell className="library-page">
    <ExtensionActionTarget actionId="review-backups" routeId="backups" className="grid min-w-0 gap-5">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-bold tracking-tight sm:text-4xl">Backups</h1>
        <div className="flex flex-wrap items-center gap-2 max-sm:order-last max-sm:w-full sm:ml-auto">
          <Button variant="outline" onClick={() => setComplete(true)}><Layers />Complete backups</Button>
          {scheduleControl}
        </div>
        <DisabledAction disabled={busy || !!writeWarning || !apps.length} reason={writeWarning || (stale ? 'Refresh app status first.' : !apps.length ? 'Install an app to back it up.' : 'Waiting for the current operation to finish.')}>
          <Primary size="lg" disabled={busy || !!writeWarning || !apps.length} onClick={() => show(current?.app ? { kind: 'create', app: current.app } : { kind: 'choose' })}>
            <Plus />{current?.app ? 'Back up now' : 'New backup'}
          </Primary>
        </DisabledAction>
      </header>
      <div className="flex items-center gap-4 rounded-2xl border border-white/10 bg-linear-to-r from-sky-900 to-teal-900 p-4 sm:px-6">
        <FolderOpen className="hidden size-14 shrink-0 -rotate-6 fill-cyan-300/40 text-cyan-100 sm:block" />
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="font-semibold sm:text-xl">
              {stale ? 'Refresh to check app status' : apps.length ? appCount + ' of ' + apps.length + (apps.length === 1 ? ' app backed up' : ' apps backed up') : 'Local app backups'}
            </h2>
            {unavailable > 0 && <ContextChip label={unavailable === 1 ? '1 copy unavailable' : unavailable + ' copies unavailable'} title="Missing or unreadable backups">
              <p>Autark skipped copies with missing or unreadable files. It left the remaining files on the drive.</p>
              <p>Check the backup drive, then make a new backup for any app listed under No backup.</p>
            </ContextChip>}
          </div>
          <p className="mt-1 text-[13px] text-cyan-50/90">{next
            ? (Date.parse(next) <= Date.now() ? 'Scheduled backups due' : 'Next backup · ' + new Date(next).toLocaleString()) + ' · ' + drive
            : 'Keep as many copies as space allows. Backups can be lost if this drive fails.'}</p>
        </div>
        <button className="flex shrink-0 items-center gap-1 text-sm font-semibold text-cyan-100" aria-label="How backups work"
          onClick={() => show({ kind: 'help' })}><span className="hidden lg:inline">How backups work</span><Info className="size-5" /></button>
      </div>
      {schedule.data?.warning && <p role="alert" className="text-amber-200">{schedule.data.warning}</p>}
      {stale && !schedule.data?.warning && <p role="alert">Backup actions paused. Check the connection and refresh status.</p>}
      {running && <JobProgress job={running} compact />}
      {!panel && failed}
      <section className="backup-browser" aria-label="Backup explorer">
        <div className="flex flex-wrap items-center gap-2 border-b border-white/10 bg-slate-800 p-3">
          <button aria-label="Browse folders" aria-expanded={browse} className="p-1 md:hidden" onClick={() => setBrowse(!browse)}>
            {browse ? <X /> : <FolderOpen />}
          </button>
          <div className="flex min-w-0 flex-1 items-center gap-1 text-sm">
            <button aria-label="Browse all backups" className="flex items-center gap-2 text-slate-300" onClick={() => openFolder('')}><HardDrive className="size-4" /><span className="hidden sm:inline">Backups</span></button>
            <ChevronRight className="size-4 shrink-0 text-slate-400" /><b className="truncate">{locationName}</b>
          </div>
          <label className="relative order-last w-full md:order-none md:w-1/3 md:max-w-68">
            <Search className="absolute top-2.5 left-3 size-4 text-slate-400" />
            <Input type="search" className="rounded-xl bg-slate-950/50 pl-9" aria-label="Search this folder" placeholder="Search this folder"
              value={query} onChange={e => setQuery(e.target.value)} />
          </label>
          <button aria-label="Refresh backup status" title="Refresh backup status" className="p-2" onClick={refresh}>
            <RefreshCw className={cn('size-4', backups.isFetching && 'animate-spin')} />
          </button>
          <div className="flex rounded-xl bg-slate-950/50 p-1">
            {([List, LayoutGrid] as const).map((Icon,i) => <button key={i} aria-pressed={grid === !!i} aria-label={i ? 'Grid view' : 'List view'}
              className="rounded-lg p-1.5 text-slate-300 aria-pressed:bg-slate-600 aria-pressed:text-white" onClick={() => setGrid(!!i)}>
              <Icon className="size-4" /></button>)}
          </div>
        </div>
        <div className="backup-panes">
          <nav aria-label="Backup folders" className={cn('backup-folders', !browse && 'hidden md:block')}>
            <h3>Locations</h3>
            <button aria-pressed={!location} onClick={() => openFolder('')}><HardDrive /><b className="truncate font-medium">{drive}</b><span>{copies.length}</span></button>
            <button aria-pressed={location === 'missing'} onClick={() => openFolder('missing')}><FolderOpen />No backup<span>{missing.length}</span></button>
            <h3>App folders</h3>
            {folders.map(folder => <button key={folder.id} aria-pressed={location === folder.id} onClick={() => openFolder(folder.id)}>
              <Folder className="fill-amber-300/20 text-amber-200" />
              <b className="min-w-0 text-left font-medium [overflow-wrap:anywhere]">{folder.name}{!folder.app && ' · Removed'}</b><span>{folder.copies.length}</span>
            </button>)}
          </nav>
          <section key={location} aria-label="Folder contents" className={cn('min-w-0 px-2 pb-3', browse && 'hidden md:block')}>
            <div className="backup-sort">
              {(['Name', 'Created', 'Size'] as const).map(key => <button key={key} aria-pressed={sort === key}
                onClick={() => { setDescending(sort === key ? !descending : key !== 'Name'); setSort(key); }}>
                {key}{sort === key && (descending ? <ArrowDown /> : <ArrowUp />)}
              </button>)}
            </div>
            <div className={cn('grid gap-1', grid && 'backup-grid')} onKeyDown={e => {
              if (!['ArrowUp', 'ArrowDown', 'Home', 'End'].includes(e.key)) return;
              const index = entries.indexOf(selection);
              const next = e.key === 'Home' ? 0 : e.key === 'End' ? entries.length - 1 : index + (e.key === 'ArrowUp' ? -1 : 1);
              if (!entries[next]) return;
              e.preventDefault();
              select(entries[next].id);
              (e.currentTarget.children[next] as HTMLButtonElement).focus();
            }}>
              {entries.map(entry => {
                const { copy, folder } = entry;
                return <button className="backup-item" key={entry.id} aria-pressed={entry === selection}
                  onClick={() => inspect(entry)} onDoubleClick={() => show({ kind: 'details', entry })}>
                  <span>{icon(folder, grid ? 'size-11' : 'size-8')}
                    <span className="min-w-0"><b>{folder.name}</b><small>{!folder.app ? 'Removed app' : !copy ? folder.app.status
                      : (copy.id === folder.copies[0].id ? 'Latest' : 'Earlier') + (copy.scheduled ? ' · Scheduled' : '')}</small></span>
                  </span>
                  {copy ? <>
                    <time dateTime={copy.created} title={fullDate(copy)}>{formatLocalizedDateTime(copy.created)}</time>
                    <span>{size(copy.bytes)}</span></> : <small>No backup</small>}
                </button>;
              })}
            </div>
            {!entries.length && <div className="grid justify-items-center gap-3 p-8 text-center text-sm">
              <FolderOpen className="size-8 text-slate-400" />
              {query ? <button onClick={() => setQuery('')}>No matches. Clear search</button>
                : !folders.length ? <Link to="/discover">Install an app in Discover to get started</Link>
                : <button onClick={() => openFolder('')}>No apps here. Browse backups</button>}
            </div>}
          </section>
          <aside className="backup-details hidden md:flex" aria-label="Selection details">
            {selection ? <>
              <div className="grid justify-items-center gap-1 text-center">
                {icon(selection.folder, 'mb-1 size-12')}
                <h2 className="text-lg font-semibold">{selection.folder.name}</h2>
                <span className={selection.copy ? 'text-xs text-emerald-200' : 'text-xs text-slate-300'}>{selection.copy ? selection.copy.scheduled ? 'Scheduled backup' : 'Local backup' : 'No backup available'}</span>
              </div>
              {details(selection)}
            </> : <p>Select a backup or app</p>}
          </aside>
        </div>
        <div className="flex justify-between gap-2 border-t border-white/10 px-4 py-2.5 text-xs text-slate-300">
          <span>{files.length} {files.length === 1 ? 'backup' : 'backups'} · {size(total)}</span>
          {selection?.copy && <span>Copy {selection.copy.id.slice(-8)}</span>}
        </div>
      </section>
    </ExtensionActionTarget>
    {complete && <CompleteBackupsDialog appCount={apps.length + state.blockedRegistrations.length} blocked={!!state.blockedRegistrations.length} drive={drive} writeWarning={writeWarning}
      busy={busy || active.some(job => JOB_FAMILIES.appLifecycle.includes(job.type))}
      close={() => setComplete(false)} inspect={async id => {
        const source = copies.some(c => c.id === id) ? folders : backupFolders(apps, (await backups.refetch()).data?.entries ?? []);
        const folder = source.find(f => f.copies.some(copy => copy.id === id));
        const copy = folder?.copies.find(c => c.id === id);
        if (folder && copy) {
          setComplete(false);
          openFolder(folder.id);
          select(id);
          show({ kind: 'details', entry: { id, folder, copy } });
        } else {
          setComplete(false);
          refresh();
        }
      }} />}
    <Dialog open={!!panel} onOpenChange={open => { if (!open) show(); }}>
      {panel && <ProjectDialogContent light compact onCloseAutoFocus={event => {
        event.preventDefault();
        opener.current?.focus();
      }}>
        <ProjectDialogBody>
          <DialogHeader>
            <DialogTitle className="pr-6 text-xl">{panel.kind === 'help' ? 'How backups work' : panel.kind === 'choose' ? 'Choose an app'
              : panel.kind === 'create' ? 'Back up ' + panel.app.name : panel.kind === 'details' ? panel.entry.folder.name
              : panel.kind === 'delete' ? 'Delete this backup?' : panel.kind === 'replace' ? 'Restore app?' : 'Restore as new app'}</DialogTitle>
            <DialogDescription>{panelCopy ? panelCopy.name + ' · ' + fullDate(panelCopy) + ' · ' + size(panelCopy.bytes) + ' · Copy ' + panelCopy.id.slice(-8)
              : 'App settings, keys and data folders · ' + drive}</DialogDescription>
          </DialogHeader>
          {panel.kind === 'help' && <>
            <p>Every backup adds a separate copy. Use Schedule to choose apps, a time and how many automatic copies to keep. Manual and safety copies stay until you delete them. Backups remain available even if you delete the app.</p>
            <p>Running apps stop during the copy and restart automatically. A stopped app stays stopped.</p>
            <div className="project-decision">Only local named volumes are included. Files inside containers and external services are excluded. Keep separate copies off the server in case the drive fails.</div>
          </>}
          {panel.kind === 'choose' && folders.map(folder => folder.app && <Button key={folder.id} variant="outline"
            className="justify-start" onClick={() => show({ kind: 'create', app: folder.app! })} disabled={blocked(folder)}>
            {icon(folder, 'size-8')} {folder.name}<span className="ml-auto text-xs">{folder.app.status}</span><ChevronRight />
          </Button>)}
          {writeWarning && (panel.kind === 'replace' || panel.kind === 'create') && <p role="alert">{writeWarning}</p>}
          {copyUnavailable && <p role="alert">This copy is no longer available. Check the backup drive or choose another copy.</p>}
          {!copyUnavailable && panel.kind === 'details' && <div className="backup-details flex">{details(panel.entry)}</div>}
          {panel.kind === 'create' && <>
            <p className="project-decision">{backupNotice(panel.app)}</p><p>This adds a new backup and keeps earlier copies.</p>
          </>}
          {panel.kind === 'replace' && <div className="project-decision space-y-3">
            <b>Replace the current settings and saved data for {panelFolder?.name}?</b>
            <p>Autark saves a safety copy first. The app keeps its current access and will be unavailable during the restore.</p>
            {panelApp && <p>{projectStopped(panelApp) ? 'The app will stay stopped.' : 'Autark will restart the app automatically.'}</p>}
          </div>}
          {panel.kind === 'restore' && <p className="project-decision">The restored app will be stopped and accessible only on this server. Review it in My Apps before starting. Existing apps stay untouched.</p>}
          {panel.kind === 'delete' && <p className="rounded-xl bg-red-50 p-4 text-red-900">This permanently deletes only this backup. {panel.copy.setId && 'Its complete backup set will become incomplete. '}Other copies and the app stay untouched.</p>}
          {failed}
        </ProjectDialogBody>
        <footer className="flex flex-wrap justify-end gap-2 border-t bg-white">
          <Button variant="outline" onClick={() => show()}>{panelCopy || panel.kind === 'create' ? 'Cancel' : 'Close'}</Button>
          {panel.kind === 'create' && <Button className="project-primary" disabled={actionDisabled}
            onClick={() => execute({ kind: 'create', projectId: panel.app.id })}>Back up</Button>}
          {panel.kind === 'delete' && <Button className="bg-red-700 text-white hover:bg-red-800" disabled={actionDisabled}
            onClick={() => execute({ kind: 'delete', id: panel.copy.id })}>Delete backup</Button>}
          {(panel.kind === 'restore' || panel.kind === 'replace') && <Button className="project-primary"
            disabled={actionDisabled || (panel.kind === 'replace' && !panelApp)}
            onClick={() => execute({ kind: 'restore', id: panel.copy.id, replace: panel.kind === 'replace' })}>
            {panel.kind === 'replace' ? 'Replace and restore' : 'Restore as new app'}
          </Button>}
        </footer>
      </ProjectDialogContent>}
    </Dialog>
  </PageShell>;
}

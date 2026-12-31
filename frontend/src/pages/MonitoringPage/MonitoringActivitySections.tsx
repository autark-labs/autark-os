import { ProjectDialogBody, ProjectDialogContent, ProjectDisclosure } from '@/components/autark-os/ProjectDialogContent';
import { Dialog, DialogDescription, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { useEffect, useState, type ReactNode } from 'react';
import {
  Activity,
  AlertTriangle,
  BarChart3,
  CheckCircle2,
  Columns2,
  Search,
  ChevronRight,
  Clock3,
  Download,
  HeartPulse,
  Info,
  PackageOpen,
  ShieldCheck,
  Wrench,
  type LucideIcon,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { apiErrorMessage } from '@/api/httpClient';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { LocalizedDateTime } from '@/components/autark-os/LocalizedDateTime';
import { RefreshStatus } from '@/components/RefreshStatus';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { ProjectDarkControlButton } from '@/components/primitives/ProjectButtons';
import { ProjectInlineEmptyState as EmptyState } from '@/components/primitives/EmptyState';
import { buildAppRemediationFromIssue } from '@/lib/appRemediation';
import { cn } from '@/lib/utils';
import type { ActivityLog } from '@/types/activity';
import type { AppReliabilityIssue } from '@/types/app';
import type { useMonitoringRepository } from '@/repositories/monitoringRepository';
import { applicationDeepLinkForManagedApp } from '../ApplicationsPage/extensions/ApplicationsPage.deepLinks';
import { humanize } from './extensions/MonitoringPage.viewModels';

type MonitoringRepository = ReturnType<typeof useMonitoringRepository>;
type MonitoringActivityWorkspaceProps = {
  activity: ActivityLog[];
  monitoring: MonitoringRepository;
  advancedMetrics: ReactNode;
  category: string;
  categoryFilters: string[];
  diagnosticsExporting: boolean;
  level: string;
  levelFilters: string[];
  onCategoryChange: (value: string) => void;
  onExportDiagnostics: () => void;
  onLevelChange: (value: string) => void;
  timeZone: string;
};

const categoryLabels: Record<string, string> = {
  'app-related': 'App-related events',
  access: 'Access',
  api: 'API',
  backup: 'Backups',
  health: 'Health',
  install: 'App installs',
  pro: 'Autark Pro',
  repair: 'Repairs',
  system: 'System',
};

export function MonitoringActivityWorkspace({
  activity,
  monitoring,
  advancedMetrics,
  category,
  categoryFilters,
  diagnosticsExporting,
  level,
  levelFilters,
  onCategoryChange,
  onExportDiagnostics,
  onLevelChange,
  timeZone,
}: MonitoringActivityWorkspaceProps) {
  const [view, setView] = useState('history');
  const [selectedEventId, setSelectedEventId] = useState<number | null>(null);
  const { activityQuery, reliabilityQuery, refresh } = monitoring;
  const [search, setSearch] = useState('');
  const [split, setSplit] = useState(false);
  useEffect(() => {
    const desktop = window.matchMedia('(min-width: 64rem)');
    const resetLayout = () => {
      if (!desktop.matches) setSplit(false);
    };
    desktop.addEventListener('change', resetLayout);
    return () => desktop.removeEventListener('change', resetLayout);
  }, []);
  const term = search.trim().toLowerCase();
  const events = !term
    ? activity
    : activity.filter(event =>
        [event.title, event.message, event.appId, event.action, event.outcome, event.category, event.level, event.createdAt, event.details].some(
          value => value?.toLowerCase().includes(term),
        ),
      );
  const selectedEvent = events.find(event => event.id === selectedEventId) ?? events[0];
  const error = activityQuery.error ? apiErrorMessage(activityQuery.error, 'Activity could not be loaded.') : null;

  return (
    <section className="space-y-5">
      <header className="library-heading">
        <h1>Activity Log</h1>
        {view === 'history' && (
          <label className="flex min-w-0 items-center gap-2 rounded-full border border-white/15 bg-white/5 px-4 py-2 focus-within:ring-2 focus-within:ring-ring">
            <Search aria-hidden className="size-4 text-muted-foreground" />
            <input
              aria-label="Search activity"
              placeholder="Search activity"
              type="search"
              className="min-w-0 text-sm outline-none"
              value={search}
              onChange={event => setSearch(event.target.value)}
            />
          </label>
        )}
        <DisabledAction disabled={diagnosticsExporting} reason="Diagnostics export is already being prepared.">
          <ProjectDarkControlButton disabled={diagnosticsExporting} onClick={onExportDiagnostics}>
            <Download className="size-4" />
            Export redacted metrics
          </ProjectDarkControlButton>
        </DisabledAction>
      </header>
      <Tabs className="gap-4" value={view} onValueChange={setView}>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <TabsList className="library-tabs">
            <TabsTrigger value="history">
              <Activity />
              History
            </TabsTrigger>
            <TabsTrigger value="metrics">
              <BarChart3 />
              System metrics
            </TabsTrigger>
          </TabsList>
          {view === 'history' && (
            <RefreshStatus
              error={error}
              intervalLabel="History updates every 10s"
              onRefresh={() => void refresh()}
              refreshing={activityQuery.isFetching}
              updatedAt={activityQuery.dataUpdatedAt ? new Date(activityQuery.dataUpdatedAt) : null}
            />
          )}
        </div>
        <TabsContent value="history" className="min-w-0 space-y-3">
          <div className="flex flex-wrap items-center gap-2">
            <ActivityFilterBar
              category={category}
              categoryFilters={categoryFilters}
              level={level}
              levelFilters={levelFilters}
              onCategoryChange={onCategoryChange}
              onLevelChange={onLevelChange}
            />
            <ProjectDarkControlButton
              aria-pressed={split}
              className="ml-auto hidden aria-pressed:border-sky-300 lg:inline-flex"
              onClick={() => setSplit(!split)}
            >
              <Columns2 className="size-4" />
              Split view
            </ProjectDarkControlButton>
          </div>
          <CurrentIssues query={reliabilityQuery} />
          <div className={cn('min-w-0', split && 'grid grid-cols-[minmax(0,1fr)_19rem] items-start gap-4')}>
            {error && !activityQuery.data ? (
              <PageLoadError model={{ title: 'History is unavailable', message: error }} onRetry={() => void activityQuery.refetch()} />
            ) : (
              <ActivityEventWorkspace
                description={
                  category === 'app-related'
                    ? 'App-related events within the latest 120 records matching this level.'
                    : 'Latest 120 matching events, newest first.'
                }
                events={events}
                filtered={!!term || category !== 'all' || level !== 'all'}
                isLoading={activityQuery.isLoading}
                onClearFilters={() => {
                  setSearch('');
                  onCategoryChange('all');
                  onLevelChange('all');
                }}
                onSelect={split ? setSelectedEventId : undefined}
                selectedEventId={selectedEvent?.id ?? null}
                timeZone={timeZone}
              />
            )}
            {split && (
              <section
                aria-label="Selected activity"
                className="library-panel sticky top-4 max-h-[calc(100dvh-7rem)] overflow-auto p-4 [overflow-wrap:anywhere]"
              >
                <h2 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Selected activity</h2>
                {selectedEvent ? (
                  <div key={selectedEvent.id} className="mt-3 grid gap-3">
                    <h3 className="font-bold">{selectedEvent.title}</h3>
                    <p className="text-sm text-slate-300">{selectedEvent.message}</p>
                    <EventFacts event={selectedEvent} timeZone={timeZone} />
                  </div>
                ) : (
                  <p className="mt-3 text-sm text-muted-foreground">No event selected.</p>
                )}
              </section>
            )}
          </div>
        </TabsContent>
        <TabsContent value="metrics" className="min-w-0">
          {advancedMetrics}
        </TabsContent>
      </Tabs>
    </section>
  );
}

function ActivityFilterBar({
  category,
  categoryFilters,
  level,
  levelFilters,
  onCategoryChange,
  onLevelChange,
}: {
  category: string;
  categoryFilters: string[];
  level: string;
  levelFilters: string[];
  onCategoryChange: (value: string) => void;
  onLevelChange: (value: string) => void;
}) {
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-3">
      <Select onValueChange={onCategoryChange} value={category}>
        <SelectTrigger aria-label="Filter activity by category" className="h-8 w-48 border-border bg-app-surface text-xs" size="sm">
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {categoryFilters.map(option => (
            <SelectItem key={option} value={option}>
              {option === 'all' ? 'All events' : (categoryLabels[option] ?? humanize(option))}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      <div className="flex min-w-0 flex-wrap items-center gap-1">
        {levelFilters.map(option => (
          <button
            aria-pressed={level === option}
            className={cn(
              'h-8 rounded-full px-3 text-xs font-medium transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
              level === option ? 'bg-sky-50 text-slate-900' : 'text-muted-foreground hover:bg-accent hover:text-foreground',
            )}
            key={option}
            onClick={() => onLevelChange(option)}
            type="button"
          >
            {levelLabel(option)}
          </button>
        ))}
      </div>
    </div>
  );
}

function ActivityEventWorkspace({
  description,
  events,
  filtered,
  isLoading,
  onClearFilters,
  onSelect,
  selectedEventId,
  timeZone,
}: {
  description: string;
  events: ActivityLog[];
  filtered: boolean;
  onClearFilters: () => void;
  isLoading: boolean;
  onSelect?: (id: number) => void;
  selectedEventId: number | null;
  timeZone: string;
}) {
  if (isLoading) return <EmptyState title="Loading activity" description="Autark-OS is checking recent events." />;
  if (!events.length)
    return (
      <div className="space-y-2">
        <EmptyState
          title={filtered ? 'No events match these filters' : 'No activity recorded yet'}
          description={filtered ? 'Try another search, event type or level.' : 'Recorded work will appear here as you use Autark-OS.'}
        />
        {filtered && <ProjectDarkControlButton onClick={onClearFilters}>Clear filters</ProjectDarkControlButton>}
      </div>
    );

  const { day, clock } = activityFormatters(timeZone);
  const today = day.format(new Date());
  const groups = new Map<string, ActivityLog[]>();
  for (const event of events) {
    const date = Date.parse(event.createdAt);
    const label = Number.isNaN(date) ? 'Date unavailable' : day.format(date);
    if (!groups.has(label)) groups.set(label, []);
    groups.get(label)?.push(event);
  }
  return (
    <div className="min-w-0 space-y-4">
      <p className="text-xs text-muted-foreground">{description}</p>
      {Array.from(groups, ([date, rows]) => (
        <section key={date}>
          <h2 className="mb-2 text-lg font-semibold">
            {date === today ? 'Today' : date} <span className="ml-1 text-sm font-normal text-muted-foreground">{rows.length}</span>
          </h2>
          <div className="library-panel divide-y divide-white/10">
            {rows.map(event => (
              <ActivityEventRow
                key={event.id}
                event={event}
                onSelect={onSelect}
                selected={event.id === selectedEventId}
                timeZone={timeZone}
                clock={clock}
              />
            ))}
          </div>
        </section>
      ))}
    </div>
  );
}

function activityFormatters(timeZone: string) {
  const format = (zone: string) => ({
    day: new Intl.DateTimeFormat(undefined, { dateStyle: 'long', timeZone: zone }),
    clock: new Intl.DateTimeFormat(undefined, { timeStyle: 'short', timeZone: zone }),
  });
  try {
    return format(timeZone);
  } catch {
    return format('UTC');
  }
}

function ActivityEventRow({
  event,
  onSelect,
  selected,
  timeZone,
  clock,
}: {
  event: ActivityLog;
  onSelect?: (id: number) => void;
  selected: boolean;
  timeZone: string;
  clock: Intl.DateTimeFormat;
}) {
  const Icon = eventIcon(event);
  const date = Date.parse(event.createdAt);
  const row = (
    <button
      aria-pressed={onSelect ? selected : undefined}
      className={cn(
        'flex w-full items-center gap-3 px-4 py-3 text-left transition first:rounded-t-2xl last:rounded-b-2xl hover:bg-white/5 focus-visible:ring-2 focus-visible:ring-ring',
        onSelect && selected && 'bg-cyan-400/10',
      )}
      onClick={() => onSelect?.(event.id)}
      type="button"
    >
      <span className={cn('grid size-9 shrink-0 place-items-center rounded-xl border', eventIconTone(event))}>
        <Icon aria-hidden="true" className="size-4" />
      </span>
      <span className="min-w-0 flex-1">
        <span className="line-clamp-2 break-words text-sm font-semibold sm:line-clamp-1">{event.title}</span>
        <span className="mt-0.5 block truncate text-xs text-slate-300">
          {event.appId && event.appId + ' · '}
          {event.message}
        </span>
      </span>
      <span className="hidden max-w-28 truncate text-xs text-muted-foreground md:block">
        {categoryLabels[event.category] ?? humanize(event.category)}
      </span>
      <time dateTime={event.createdAt} className="shrink-0 text-right text-xs tabular-nums text-slate-300 sm:w-20">
        {Number.isNaN(date) ? '—' : clock.format(date)}
      </time>
      <ChevronRight aria-hidden className="hidden size-4 shrink-0 text-muted-foreground sm:block" />
    </button>
  );
  if (onSelect) return row;
  return (
    <Dialog>
      <DialogTrigger asChild>{row}</DialogTrigger>
      <ProjectDialogContent light compact>
        <ProjectDialogBody>
          <DialogTitle className="mr-7 text-xl font-bold">{event.title}</DialogTitle>
          <DialogDescription className="project-decision text-sm">{event.message}</DialogDescription>
          <EventFacts event={event} timeZone={timeZone} />
        </ProjectDialogBody>
      </ProjectDialogContent>
    </Dialog>
  );
}

function CurrentIssues({ query }: { query: MonitoringRepository['reliabilityQuery'] }) {
  const issues = query.data?.issues ?? [];
  return (
    <aside aria-label="Current app issues" className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
      {query.error ? (
        <RefreshStatus
          error={apiErrorMessage(query.error, 'Current app issues could not be checked.')}
          onRefresh={() => void query.refetch()}
          refreshing={query.isFetching}
          updatedAt={query.dataUpdatedAt ? new Date(query.dataUpdatedAt) : null}
        />
      ) : null}
      {!query.data ? (
        <p className="text-sm text-muted-foreground">
          {query.error ? 'Current issues are unavailable. History is still available.' : 'Checking current app issues…'}
        </p>
      ) : issues[0] ? (
        <AttentionIssueCard issue={issues[0]} remainingCount={issues.length - 1} />
      ) : (
        <p className="text-sm text-muted-foreground">
          {query.error ? 'No app issues in the last confirmed check.' : 'No current app issues reported.'}
        </p>
      )}
      <Link className="inline-flex items-center gap-1 text-sm text-primary" to="/apps">
        Open My Apps <ChevronRight className="size-4" />
      </Link>
    </aside>
  );
}

function AttentionIssueCard({ issue, remainingCount }: { issue: AppReliabilityIssue; remainingCount: number }) {
  const remediation = buildAppRemediationFromIssue(issue);
  const destination = issue.appId ? applicationDeepLinkForManagedApp(issue.appId) : '/apps';
  return (
    <section className="w-full rounded-xl border border-amber-300/25 bg-amber-400/5 p-3">
      <div className="flex gap-2">
        <span className="grid size-7 shrink-0 place-items-center rounded-lg border border-amber-300/25 bg-amber-400/10 text-amber-100">
          <AlertTriangle aria-hidden="true" className="size-3.5" />
        </span>
        <div className="min-w-0">
          <p className="text-xs font-semibold text-amber-100">Review available</p>
          <h3 className="mt-0.5 text-sm font-semibold text-white">{remediation?.title || `Review ${issue.appName}`}</h3>
        </div>
      </div>
      <p className="mt-3 text-xs leading-5 text-amber-100/75">{remediation?.summary || issue.message}</p>
      <ProjectDarkControlButton asChild className="mt-3 h-8 w-full border-amber-300/30 px-2.5 text-xs text-amber-100" size="sm">
        <Link to={destination}>
          {issue.repairAvailable ? 'Review repair' : 'Open My Apps'} <ChevronRight aria-hidden="true" className="size-3.5" />
        </Link>
      </ProjectDarkControlButton>
      {remainingCount > 0 && (
        <Link className="mt-2 block text-center text-xs font-medium text-amber-100/80 hover:text-amber-50" to="/apps">
          {remainingCount} more item{remainingCount === 1 ? '' : 's'} in My Apps
        </Link>
      )}
    </section>
  );
}

function EventFacts({ event, timeZone }: { event: ActivityLog; timeZone: string }) {
  return (
    <>
      <div className="grid gap-3">
        <RailFact icon={Clock3} label="Recorded" value={<LocalizedDateTime model={{ timeZone, value: event.createdAt }} />} />
        <RailFact
          icon={event.appId ? PackageOpen : Activity}
          label={event.appId ? 'Related app' : 'Scope'}
          value={event.appId || 'This server'}
        />
        <RailFact
          icon={event.category === 'repair' ? Wrench : Info}
          label="Type"
          value={categoryLabels[event.category] ?? humanize(event.category)}
        />
        <RailFact label="Outcome" value={humanize(event.outcome)} />
      </div>
      <ProjectDisclosure icon={Info} title="Technical detail">
        <RailFact label="Event ID" value={event.id} />
        <RailFact label="Timestamp" value={event.createdAt} />
        <RailFact label="Action" value={event.action} />
        <RailFact label="Level" value={humanize(event.level)} />
        {event.details && (
          <pre className="overflow-auto whitespace-pre-wrap rounded-lg bg-slate-950 p-3 text-xs leading-5 text-slate-200">{event.details}</pre>
        )}
      </ProjectDisclosure>
    </>
  );
}

function RailFact({ icon: Icon, label, value }: { icon?: LucideIcon; label: string; value: ReactNode }) {
  return (
    <div className="flex items-center gap-2 text-sm">
      {Icon && <Icon aria-hidden="true" className="size-4 shrink-0 opacity-70" />}
      <span className="opacity-80">{label}</span>
      <span className="ml-auto min-w-0 text-right font-semibold">{value}</span>
    </div>
  );
}

function eventIcon(event: ActivityLog) {
  if (event.level === 'error') return AlertTriangle;
  if (event.category === 'repair') return Wrench;
  if (event.category === 'health') return HeartPulse;
  if (event.category === 'access') return ShieldCheck;
  if (event.category === 'pro') return ShieldCheck;
  if (event.level === 'success') return CheckCircle2;
  return Activity;
}

function eventIconTone(event: ActivityLog) {
  if (event.level === 'error' || event.outcome === 'failed') return 'border-rose-300/25 bg-rose-400/10 text-rose-100';
  if (event.level === 'warning' || event.outcome === 'needs_attention') return 'border-amber-300/25 bg-amber-400/10 text-amber-100';
  if (event.level === 'success') return 'border-emerald-300/25 bg-emerald-400/10 text-emerald-100';
  return 'border-cyan-300/25 bg-cyan-400/10 text-cyan-100';
}

function levelLabel(level: string) {
  if (level === 'all') return 'All levels';
  if (level === 'warning') return 'Warnings';
  if (level === 'success') return 'Completed';
  if (level === 'info') return 'Updates';
  if (level === 'error') return 'Errors';
  return humanize(level);
}

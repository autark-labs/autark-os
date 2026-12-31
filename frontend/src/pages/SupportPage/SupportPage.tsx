import { useNetworkDiagnostics } from '@/repositories/networkRepository';
import { HostSetupPanel } from '../NetworkPage/HostSetupPanel';
import { DiagnosticRow } from '../NetworkPage/NetworkPage.shared';
import { isManagedApplication } from '@/repositories/applicationStateRepository.logic';
import '@/components/autark-os/project-surface.css';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { diagnosticsOptions, useSystemDoctorQuery } from '@/repositories/systemRepository';
import { useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { CheckCircle2, ChevronDown, CircleAlert, ClipboardList, Copy, Download, FileText, LifeBuoy, ListChecks, LockKeyhole, RefreshCw, Server, ShieldCheck, TerminalSquare } from 'lucide-react';
import type { LucideIcon } from 'lucide-react';
import { Link } from 'react-router-dom';
import { SystemAPIClient } from '@/api/SystemAPIClient';
import { apiErrorMessage } from '@/api/httpClient';
import { MetadataBadge } from '@/components/autark-os/MetadataBadge';
import { StatusBadge, type StatusBadgeTone } from '@/components/autark-os/StatusBadge';
import { ContextChip } from '@/components/autark-os/ContextChip';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { Button } from '@/components/ui/button';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { PageLoadingState } from '@/components/autark-os/PageLoadingState';
import { PageShell } from '@/components/layout/PageShell';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { showActionErrorNotification, showActionNotification } from '@/lib/actionNotifications';
import { copyText } from '@/lib/copyText';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { useSettingsDialog } from '@/contexts/SettingsDialogContext';
import { cn } from '@/lib/utils';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import type { ApplicationView } from '@/types/applicationState';
import type { AppRuntimeView } from '@/types/app';
import type { SupportBundle, SupportFinding, SupportSummary, SystemDoctorStatus, SystemSetupStatus } from '@/types/system';
import { formatDate, humanize, productionConflictSummary, shortSha } from './SupportPage.logic';
import { downloadSupportReport } from './SupportPage.supportReport';
import { FindingCard, InfoLine, LogLine, RedactionRuleCard, RelatedLink, SectionHeader, SupportInset } from './SupportPage.components';

type NotebookHealthCheck = {
  id: string;
  message: string;
  detail: string;
  label: string;
  status: string;
  tone: 'neutral' | 'success' | 'warning';
};

const supportLogsKey = ['system', 'support-logs', 160] as const;

function ConnectionChecks() {
  const checks = useNetworkDiagnostics();
  if (!checks.data) return <p>{checks.isPending ? 'Checking network…' : 'Connection checks unavailable.'}</p>;
  return <div className="grid gap-2 md:grid-cols-2">
    {checks.isError && <p role="alert">Refresh failed. Showing the last connection checks.</p>}
    {[...checks.data.checks, ...checks.data.appChecks].map(item => <DiagnosticRow item={item} key={item.id} />)}
  </div>;
}

function SupportPage() {
  const queryClient = useQueryClient();
  const { openSettings } = useSettingsDialog();
  const appState = useApplicationStateRepository();
  const [bundle, setBundle] = useState<SupportBundle | null>(null);
  const [bundleBusy, setBundleBusy] = useState(false);
  const diagnostics = useQuery(diagnosticsOptions);
  const doctorQuery = useSystemDoctorQuery();
  const setup = diagnostics.data?.setup ?? null;
  const summary = diagnostics.data?.summary;
  const failure = diagnostics.error ?? doctorQuery.error;
  const error = failure ? apiErrorMessage(failure, 'Diagnostics could not be loaded.') : null;
  const refreshing = diagnostics.isFetching || doctorQuery.isFetching;

  async function refresh() {
    const [checks, status] = await Promise.all([
      diagnostics.refetch(),
      doctorQuery.refetch(),
      appState.refresh().catch(() => undefined),
      queryClient.invalidateQueries({ queryKey: supportLogsKey }),
    ]);
    if (checks.error || status.error || !status.data) return;
    const doctor = status.data;
    showActionNotification({
      ok: doctor.status !== 'needs_attention',
      severity: doctor.status === 'needs_attention' ? 'warning' : 'success',
      title: doctor.headline,
      message: doctor.summary,
    }, doctor.headline);
  }

  async function generateBundle() {
    setBundleBusy(true);
    try {
      setBundle(await SystemAPIClient.supportBundle());
      showActionNotification({ ok: true, severity: 'success', title: 'Support report ready', message: 'Download or copy the redacted report below.' }, 'Support report ready');
    } catch (err) {
      showActionErrorNotification(err, 'Support report failed');
    } finally {
      setBundleBusy(false);
    }
  }

  async function copyBundle() {
    if (!bundle) return;
    const result = await copyText(bundle.bundleText);
    if (result.ok) {
      showActionNotification({ ok: true, severity: 'success', title: 'Support report copied', message: 'Redacted diagnostics are ready to share.' }, 'Support report copied');
      return;
    }
    showActionNotification({ ok: false, severity: 'warning', title: 'Copy unavailable', message: result.message }, 'Copy unavailable');
  }

  function downloadBundle() {
    if (!bundle) return;
    if (downloadSupportReport(bundle.bundleText, bundle.generatedAt)) {
      showActionNotification({ ok: true, severity: 'success', title: 'Download started', message: 'Your browser is downloading the redacted report.' }, 'Download started');
      return;
    }
    showActionNotification({ ok: false, severity: 'warning', title: 'Download unavailable', message: 'Your browser could not start a download. Select the report below and copy it manually.' }, 'Download unavailable');
  }

  const evidencedApplications = useMemo(() => appState.applications.filter((application) => Boolean(application.evidence)), [appState.applications]);
  const managedApps = useMemo(() => appState.applications.filter(isManagedApplication).map(application => application.runtime), [appState.applications]);
  const findings = summary?.findings || [];
  const redactionRules = bundle?.redactionRules || summary?.redactionRules || [];
  const healthChecks = notebookHealthChecks(doctorQuery.data ?? null, setup);
  const conflict = productionConflictSummary(setup);
  const ownershipResources = useMemo(() => evidencedApplications
    .filter((application) => application.relationship !== 'managed' && application.relationship !== 'available'), [evidencedApplications]);
  const dockerResources = useMemo(() => evidencedApplications
    .filter((application) => application.evidence?.source === 'docker'), [evidencedApplications]);
  const repairResources = useMemo(() => managedApps.filter((app) => hasRepairDetail(app)), [managedApps]);
  const tailscaleCheck = setup?.checks?.find((check) => check.id === 'tailscale');

  if (diagnostics.isLoading || doctorQuery.isLoading) {
    return <DiagnosticsLoadingState />;
  }

  return (
    <PageShell className="library-page">
      <ExtensionActionTarget actionId="review-diagnostics" routeId="diagnostics">
        {!summary ? <DiagnosticsErrorState message={error || 'Diagnostics are unavailable.'} onRetry={refresh} /> : (
          <section className="space-y-6">
            <DiagnosticsHeader error={error} onRefresh={refresh} refreshing={refreshing || appState.isFetching} checkedAt={summary.checkedAt} />
            <Tabs defaultValue="health" className="gap-5">
              <TabsList aria-label="Diagnostics sections" className="library-tabs">
                <TabsTrigger value="health"><ListChecks aria-hidden="true" />Health checks</TabsTrigger>
                <TabsTrigger value="report"><ClipboardList aria-hidden="true" />Support report</TabsTrigger>
                <TabsTrigger value="logs"><TerminalSquare aria-hidden="true" />Technical logs</TabsTrigger>
              </TabsList>
              <TabsContent className="space-y-5" value="health">
                <HealthChecksWorkspace conflict={conflict} findings={findings} healthChecks={healthChecks} />
                <AdvancedSection icon={LockKeyhole} title="Connection checks" defaultOpen={false}>
                  <ConnectionChecks />
                  <HostSetupPanel setup={setup} />
                </AdvancedSection>
                <AdvancedSection icon={Server} title="System details">
                  <SystemDetailsWorkspace dockerResources={dockerResources} onOpenSettings={() => openSettings('advanced')} ownershipResources={ownershipResources} repairResources={repairResources} setup={setup} summary={summary} tailscaleCheck={tailscaleCheck?.message || summary.tailscaleStatus || 'Unknown'} />
                </AdvancedSection>
              </TabsContent>
              <TabsContent className="library-panel space-y-4 p-4 sm:p-5" value="report">
                <SupportReportWorkspace bundle={bundle} busy={bundleBusy} onCopy={() => void copyBundle()} onDownload={downloadBundle} onGenerate={() => void generateBundle()} />
                <AdvancedSection icon={ShieldCheck} title="What gets redacted?">
                  <p>Redaction reduces sensitive context. Review the report before sharing it.</p>
                  <div className="grid gap-3 md:grid-cols-2">{redactionRules.length ? redactionRules.map(rule => <RedactionRuleCard rule={rule} key={rule.id} />) : <p>Redaction rules are unavailable.</p>}</div>
                </AdvancedSection>
              </TabsContent>
              <TabsContent className="library-panel space-y-4 p-4 sm:p-5" value="logs">
                <TechnicalLogsWorkspace />
              </TabsContent>
            </Tabs>
          </section>
        )}
      </ExtensionActionTarget>
    </PageShell>
  );
}

function DiagnosticsHeader({ error, onRefresh, refreshing, checkedAt }: { error: string | null; onRefresh: () => void; refreshing: boolean; checkedAt?: string }) {
  return (
    <header className="library-heading">
      <h1>Diagnostics</h1>
      <div className="order-last w-full text-xs text-slate-300 sm:order-none sm:w-auto">
        {error ? <ContextChip label="Checks stale" title="Last refresh failed"><p>{error}</p><p>Previous checks remain visible. Run checks to try again.</p></ContextChip> : <span>{refreshing ? 'Checking…' : `Checked ${formatDate(checkedAt)}`}</span>}
      </div>
      <ProjectPrimaryButton aria-disabled={refreshing} aria-busy={refreshing} onClick={refreshing ? undefined : onRefresh} type="button"><RefreshCw aria-hidden="true" className={cn('size-4', refreshing && 'animate-spin')} />Run checks</ProjectPrimaryButton>
    </header>
  );
}

function HealthChecksWorkspace({ conflict, findings, healthChecks }: { conflict: ReturnType<typeof productionConflictSummary>; findings: SupportFinding[]; healthChecks: NotebookHealthCheck[] }) {
  return (
    <div className="space-y-5">
      {findings.map(finding => <FindingCard finding={finding} key={finding.id} />)}
      {conflict && (
        <div className={cn('rounded-xl border p-3', conflict.tone === 'warning' ? 'border-amber-300/30 bg-amber-400/10' : 'border-cyan-300/25 bg-cyan-400/10')}>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div><p className="text-sm font-semibold text-white">{conflict.title}</p><p className="mt-1 text-xs leading-5 text-sky-100/70">{conflict.message}</p></div>
            <ProjectPrimaryButton asChild className="h-8 shrink-0 px-2.5 text-xs"><Link to="/apps">Review existing apps</Link></ProjectPrimaryButton>
          </div>
        </div>
      )}
      <section>
        <div className="mb-3 flex flex-wrap items-baseline justify-between gap-2">
          <h2 className="text-xl font-semibold tracking-tight">Server checks</h2>
          {!findings.length && <span className="text-xs text-muted-foreground">No support findings reported.</span>}
        </div>
        <div className="library-panel divide-y divide-white/10 px-4 sm:px-5">
          {healthChecks.length ? healthChecks.map(check => <NotebookHealthCheckRow check={check} key={check.id} />)
            : <p className="py-4 text-sm text-muted-foreground">Health checks are unavailable. Run checks to try again.</p>}
        </div>
      </section>
    </div>
  );
}

function NotebookHealthCheckRow({ check }: { check: NotebookHealthCheck }) {
  const Icon = check.tone === 'warning' ? CircleAlert : check.tone === 'success' ? CheckCircle2 : ListChecks;
  const more = check.message && check.message !== check.detail;
  const content = <>
    <span className={cn('grid size-10 shrink-0 place-items-center rounded-xl', check.tone === 'warning' ? 'bg-amber-300/10 text-amber-200' : 'bg-cyan-300/10 text-cyan-200')}>
      <Icon aria-hidden className="size-5" />
    </span>
    <span className="min-w-0 flex-1 break-words">
      <span className="block font-semibold text-white">{check.label}</span>
      <span className="mt-1 block text-sm text-slate-300">{more ? check.message : check.detail}</span>
    </span>
    <span className={cn('max-w-24 text-right text-xs font-semibold', check.tone === 'warning' ? 'text-amber-200' : check.tone === 'success' ? 'text-emerald-300' : 'text-slate-300')}>{check.status}</span>
  </>;
  if (!more) return <div className="flex items-center gap-3 py-4">{content}</div>;
  return (
    <details className="group">
      <summary className="flex cursor-pointer list-none items-center gap-3 py-4">
        {content}<ChevronDown aria-hidden className="size-4 text-slate-400 group-open:rotate-180" />
      </summary>
      <p className="select-text break-words pb-4 text-sm text-slate-300 sm:pl-13">{check.detail}</p>
    </details>
  );
}

function SupportReportWorkspace({ bundle, busy, onCopy, onDownload, onGenerate }: { bundle: SupportBundle | null; busy: boolean; onCopy: () => void; onDownload: () => void; onGenerate: () => void }) {
  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <WorkspaceHeading description="Review the report before sharing it. Nothing is sent automatically." title="Support report" />
        <Button aria-disabled={busy} aria-busy={busy} onClick={busy ? undefined : onGenerate}><ClipboardList aria-hidden="true" className={cn('size-4', busy && 'animate-spin')} />{busy ? 'Generating…' : bundle ? 'Regenerate report' : 'Generate report'}</Button>
      </div>
      {bundle ? <>
        <div className="flex flex-wrap items-center justify-between gap-3">
          <p className="text-xs text-muted-foreground">Snapshot · Generated {formatDate(bundle.generatedAt)}</p>
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" size="sm" onClick={onCopy}><Copy aria-hidden="true" className="size-4" />Copy redacted report</Button>
            <Button variant="outline" size="sm" onClick={onDownload}><Download aria-hidden="true" className="size-4" />Download redacted report</Button>
          </div>
        </div>
        <pre aria-label="Report preview" tabIndex={0} className="max-h-80 select-text overflow-auto whitespace-pre-wrap rounded-xl border border-border/50 bg-background p-4 text-xs leading-6 text-muted-foreground">{bundle.bundleText}</pre>
      </> : <div className="flex min-h-48 flex-col items-center justify-center gap-3 rounded-xl border border-dashed border-border/60 p-6 text-center text-muted-foreground">
        <ClipboardList aria-hidden="true" className="size-7" />
        <p>No report generated yet.</p><p className="text-xs">Generate a report to review, copy or download it.</p>
      </div>}
    </div>
  );
}

function TechnicalLogsWorkspace() {
  const query = useQuery({
    queryKey: supportLogsKey,
    queryFn: () => SystemAPIClient.supportLogs(160),
    retry: false,
    staleTime: 0,
  });
  const logs = query.data ?? [];
  const busy = query.isFetching;
  async function onRefresh() {
    const result = await query.refetch();
    if (result.error) {
      showActionErrorNotification(result.error, 'Logs could not load');
    } else {
      showActionNotification({ ok: true, severity: 'info', title: 'Technical logs loaded', message: 'Recent redacted log lines are available below.' }, 'Technical logs loaded');
    }
  }
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-4">
        <WorkspaceHeading description="Recent backend events with sensitive details masked." title="Technical logs" />
        <Button variant="outline" aria-disabled={busy} aria-busy={busy} onClick={busy ? undefined : onRefresh}><RefreshCw aria-hidden="true" className={cn('size-4', busy && 'animate-spin')} />{busy ? 'Loading…' : 'Refresh logs'}</Button>
      </div>
      <div aria-label="Redacted logs" role="region" tabIndex={0} className="max-h-96 min-h-64 overflow-auto rounded-xl border border-border/50 bg-background p-4 font-mono text-xs leading-6">
        {query.error && <p role="alert">Logs could not load. Try Refresh logs again.</p>}
        {logs.length ? logs.map((line, index) => <LogLine key={`${line.line}-${index}`} line={line} />) : !query.error && <p className="text-muted-foreground">{busy ? 'Loading recent events…' : 'No logs were available.'}</p>}
      </div>
    </>
  );
}

function SystemDetailsWorkspace({ dockerResources, onOpenSettings, ownershipResources, repairResources, setup, summary, tailscaleCheck }: { dockerResources: ApplicationView[]; onOpenSettings: () => void; ownershipResources: ApplicationView[]; repairResources: AppRuntimeView[]; setup: SystemSetupStatus | null; summary: SupportSummary | null; tailscaleCheck: string }) {
  return (
    <div className="grid min-h-full content-start gap-3">
      <section className="grid gap-3 rounded-xl border border-sky-300/15 bg-slate-950/25 p-3 md:grid-cols-2">
        <div><p className="text-xs font-semibold uppercase tracking-wide text-sky-100/55">Instance</p><div className="mt-2 grid gap-2 text-sm"><InfoLine label="Name" value={setup?.instanceSlug || 'Unknown'} /><InfoLine label="ID" value={setup?.instanceId || 'Unknown'} /><InfoLine label="Mode" value={setup?.devMode ? 'Development' : 'Production'} /><InfoLine label="Profiles" value={setup?.activeProfiles || 'default'} /></div></div>
        <div><p className="text-xs font-semibold uppercase tracking-wide text-sky-100/55">Version</p><div className="mt-2 grid gap-2 text-sm"><InfoLine label="Version" value={summary?.version?.version || 'Unknown'} /><InfoLine label="Build" value={summary?.version?.buildSha ? shortSha(summary.version.buildSha) : 'Unknown'} /><InfoLine label="Generated" value={formatDate(summary?.checkedAt)} /></div></div>
      </section>
      <ApplicationStateContent>
      <AdvancedSection defaultOpen={false} icon={Server} title="App ownership details">{ownershipResources.length ? ownershipResources.map((application) => <ResourceLine application={application} key={application.id} />) : <p className="text-sm text-slate-400">No apps require ownership review.</p>}</AdvancedSection>
      <AdvancedSection defaultOpen={repairResources.length > 0} icon={ShieldCheck} title="App repair details">{repairResources.length ? repairResources.map((app) => <RepairLine app={app} key={app.appId} />) : <p className="text-sm text-slate-400">No app repair attempts or remediation states are currently visible.</p>}</AdvancedSection>
      <AdvancedSection defaultOpen={false} icon={FileText} title="Docker resources">{dockerResources.length ? dockerResources.map((application) => <ResourceLine application={application} key={application.id} technical />) : <p className="text-sm text-slate-400">No matching Docker evidence is present in the app inventory.</p>}</AdvancedSection>
      </ApplicationStateContent>
      <AdvancedSection defaultOpen={false} icon={LockKeyhole} title="Tailscale details"><div className="grid gap-3 md:grid-cols-2"><InfoLine label="Tailscale" value={tailscaleCheck} /><InfoLine label="Version" value={setup?.tailscaleVersion || 'Unknown'} /><InfoLine label="Instance" value={setup?.instanceSlug || 'Unknown'} /></div></AdvancedSection>
      <section className="rounded-xl border border-sky-300/15 bg-slate-950/25 p-3"><SectionHeader compact icon={LifeBuoy} title="Related pages" description="Focused views for common support tasks." /><div className="mt-3 grid gap-2 sm:grid-cols-2"><RelatedLink onClick={onOpenSettings} title="Settings" detail="Host setup checks and appliance runtime checks." /><RelatedLink to="/apps" title="My Apps" detail="Review apps that need recovery or conflict resolution." /><RelatedLink to="/access" title="Access" detail="Tailscale, private links, and home network issues." /><RelatedLink to="/activity" title="Activity Log" detail="Detailed system events for advanced troubleshooting." /></div></section>
    </div>
  );
}

function WorkspaceHeading({ description, title }: { description: string; title: string }) {
  return <div><h2 className="text-lg font-semibold">{title}</h2><p className="mt-1 text-sm text-muted-foreground">{description}</p></div>;
}

function notebookHealthChecks(doctor: SystemDoctorStatus | null, setup: SystemSetupStatus | null): NotebookHealthCheck[] {
  const checks = doctor?.checks?.length ? doctor.checks : setup?.checks || [];
  return checks.map((check) => ({
    id: check.id,
    message: check.message,
    detail: check.detail || check.message || 'No additional detail is available.',
    label: check.label,
    status: notebookCheckStatus(check.status),
    tone: notebookStatusTone(check.status),
  }));
}

function notebookCheckStatus(status: string) {
  if (status === 'ok') return 'Ready';
  if (status === 'warning') return 'Needs review';
  if (status === 'neutral') return 'Unknown';
  return humanize(status || 'unknown');
}

function notebookStatusTone(status: string): NotebookHealthCheck['tone'] {
  if (status === 'ok' || status === 'ready') return 'success';
  if (['warning', 'needs_attention', 'error', 'failed', 'blocked'].includes(status)) return 'warning';
  return 'neutral';
}

function AdvancedSection({ children, defaultOpen = false, icon: Icon, title }: { children: ReactNode; defaultOpen?: boolean; icon: LucideIcon; title: string }) {
  return (
    <Collapsible className="library-panel p-4" defaultOpen={defaultOpen}>
      <CollapsibleTrigger className="group flex w-full items-center gap-2 text-left text-sm font-medium">
        <ChevronDown aria-hidden="true" className="size-4 -rotate-90 transition-transform group-data-[state=open]:rotate-0" />
        <Icon aria-hidden="true" className="size-4 text-muted-foreground" />{title}
      </CollapsibleTrigger>
      <CollapsibleContent className="mt-4 space-y-3 text-sm text-muted-foreground">{children}</CollapsibleContent>
    </Collapsible>
  );
}

function ResourceLine({ application, technical = false }: { application: ApplicationView; technical?: boolean }) {
  const evidence = application.evidence;
  return (
    <SupportInset>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <p className="font-bold text-white">{application.name}</p>
          <p className="mt-1 text-sm text-slate-400">{application.relationshipDescription}</p>
        </div>
        <MetadataBadge>{evidence?.statusLabel || application.relationshipLabel}</MetadataBadge>
      </div>
      {technical && (
        <div className="mt-3 grid gap-2 text-xs text-slate-500 md:grid-cols-2">
          <span>State: {application.runtime?.state || evidence?.runtimeState || 'unknown'}</span>
          <span>Catalog: {application.id}</span>
          <span>Source: {evidence?.source || 'Unknown'}</span>
          <span>Relationship: {application.relationshipLabel}</span>
        </div>
      )}
    </SupportInset>
  );
}

function RepairLine({ app }: { app: AppRuntimeView }) {
  const repairEvents = (app.recentEvents || []).filter((event) => event.type.includes('repair') || event.type.includes('health') || event.type.includes('private_access')).slice(0, 3);
  return (
    <SupportInset>
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <p className="font-bold text-white">{app.appName}</p>
          <p className="mt-1 text-sm text-slate-400">{app.remediation?.summary || app.healthSnapshot?.detail || 'Autark-OS has not recorded repair detail for this app.'}</p>
        </div>
        <StatusBadge tone={repairTone(app.remediation?.tone)}>
          {app.remediation?.label || app.state}
        </StatusBadge>
      </div>
      <div className="mt-3 grid gap-2 text-xs text-slate-500 md:grid-cols-2">
        <span>Health: {app.healthSnapshot?.status || app.state}</span>
        <span>Last repair: {app.settings?.lastRepairStatus ? humanize(app.settings.lastRepairStatus) : 'No repair recorded'}</span>
        <span>Attempted: {formatDate(app.settings?.lastRepairAttemptAt || undefined)}</span>
        <span>Next action: {app.remediation?.nextActionLabel || 'No action needed'}</span>
      </div>
      {repairEvents.length > 0 && (
        <div className="mt-3 grid gap-2 border-t border-slate-700/45 pt-3 text-xs text-slate-400">
          {repairEvents.map((event) => <span key={event.id}>{formatDate(event.createdAt)} - {humanize(event.type)}: {event.message}</span>)}
        </div>
      )}
    </SupportInset>
  );
}

function DiagnosticsLoadingState() {
  return (
    <PageShell className="library-page">
      <PageLoadingState className="min-h-[520px]" model={{ description: 'Checking health, setup state, found apps, and recent logs.', title: 'Loading diagnostics' }} />
    </PageShell>
  );
}

function DiagnosticsErrorState({ message, onRetry }: { message: string; onRetry: () => void }) {
  return <PageLoadError className="rounded-none border-x-0 border-t-0 px-6 py-4" model={{ message, title: 'Diagnostics could not refresh' }} onRetry={onRetry} />;
}

function hasRepairDetail(app: AppRuntimeView) {
  const state = app.remediation?.state;
  return Boolean(state && !['healthy', 'watching'].includes(state))
    || Boolean(app.settings?.lastRepairStatus)
    || (app.recentEvents || []).some((event) => event.type.includes('repair') || event.type.includes('health') || event.type.includes('private_access'));
}

function repairTone(tone?: string): StatusBadgeTone {
  if (tone === 'critical') return 'danger';
  if (tone === 'warning') return 'warning';
  if (tone === 'success') return 'success';
  return 'neutral';
}

export default SupportPage;

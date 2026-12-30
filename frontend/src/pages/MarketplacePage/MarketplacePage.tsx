import { ComposeDialog } from './ComposeDialog';
import { ComposeProjects } from '@/components/autark-os/ComposeProjects';
import { cn } from '@/lib/utils';
import { isRecipeSource } from '@/types/discover';
import { BackupReviewDialog } from '@/components/autark-os/BackupReviewDialog';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { Info, Sparkles } from 'lucide-react';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectDarkControlButton } from '@/components/primitives/ProjectButtons';
import { RefreshStatus } from '@/components/RefreshStatus';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { PageLoadingState } from '@/components/autark-os/PageLoadingState';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { ExtensionSlot } from '@/extensions/ExtensionSlot';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from '@/components/ui/dialog';
import { apiErrorMessage } from '@/api/httpClient';
import { showActionErrorNotification, showActionNotification, showJobNotification } from '@/lib/actionNotifications';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import {
  useCatalogSourceStatus,
  useConfigureCommunity,
  useDiscoverAppsQuery,
  useDiscoverBackupMutation,
  useDiscoverInstallMutation,
  usePendingInstallIds,
  useDiscoverInstallPreviewQuery,
} from '@/repositories/discoverRepository';
import { terminalJob } from '@/repositories/jobRepository';
import type { CatalogSourceStatus, DiscoverAppView } from '@/types/discover';
import type { MarketplaceApp } from '@/types/marketplace';
import type { MarketplaceStatusFilter } from './extensions/MarketplacePage.constants';
import {
  defaultDiscoverAppId,
  downloadSources,
  imagePublishers,
  marketplaceVisibleAppViews,
  starterCatalogForDiscover,
} from './extensions/MarketplacePage.logic';
import { CustomAppsDialog } from './CustomAppsDialog';
import { MarketplaceAppDetail } from './MarketplaceAppDetail';
import { hasCustomizations, MarketplaceAppSettingsDialog } from './MarketplaceAppSettingsDialog';
import { MarketplaceAppList, MarketplaceCatalogToolbar } from './MarketplaceAppList';
import { MarketplaceAppRail } from './MarketplaceAppRail';
import { InstallWizard, InstallControls } from './MarketplaceInstallWizard';
import {
  marketplaceDetailId,
  marketplaceSearchWithDetail,
  marketplaceSearchWithoutDetail,
} from './extensions/MarketplacePage.detailRoute';
import { useDiscoverJobTracking } from './useDiscoverJobTracking';

function DiscoverLoadingState() {
  return (
    <PageShell>
      <PageLoadingState model={{ description: 'Checking the catalog, installed apps, and recent marketplace activity.', title: 'Loading Discover' }} />
    </PageShell>
  );
}

function DiscoverErrorState({ message, onRetry, title = 'Discover needs attention', className }: { message: string; onRetry: () => void; title?: string; className?: string }) {
  return <PageLoadError className={className} model={{ actionLabel: 'Retry', message, title }} onRetry={onRetry} />;
}

function MarketplacePage() {
  const applicationState = useApplicationStateRepository();
  const wideRailLayout = useDiscoverRailLayout();
  const [searchParams, setSearchParams] = useSearchParams();
  const [publisher, setPublisher] = useState('');
  const [source, setSource] = useState('');
  const [selectedCategory, setSelectedCategory] = useState('All');
  const [selectedAppId, setSelectedAppId] = useState(defaultDiscoverAppId);
  const [sortBy, setSortBy] = useState('Recommended');
  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<MarketplaceStatusFilter>('all');
  const [catalogScope, setCatalogScope] = useState('starter');
  const [setupDraft, setSetupDraft] = useState<{ appId: string; answers: Record<string, unknown> } | null>(null);
  const [backupAppId, setBackupAppId] = useState<string | null>(null);
  const [settingsAppId, setSettingsAppId] = useState<string | null>(null);
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [secondCopyId, setSecondCopyId] = useState<string | null>(null);
  const detailTriggerRef = useRef<HTMLElement | null>(null);
  const catalogScrollPositionRef = useRef(0);
  const previousDetailAppIdRef = useRef<string | null>(null);
  const recoveryAppId = searchParams.get('app');
  const explicitDetailAppId = marketplaceDetailId(searchParams);
  const detailAppId = explicitDetailAppId ?? recoveryAppId;
  const appsQuery = useDiscoverAppsQuery(applicationState);
  const catalogStatus = useCatalogSourceStatus();
  const installMutation = useDiscoverInstallMutation();
  const backupMutation = useDiscoverBackupMutation();
  const { refetch: refetchApps } = appsQuery;
  const apps = useMemo<DiscoverAppView[]>(() => appsQuery.data ?? [], [appsQuery.data]);
  const lastRefreshAt = appsQuery.dataUpdatedAt > 0 ? new Date(appsQuery.dataUpdatedAt) : null;
  const starterCatalogApps = useMemo(() => {
    const starterIds = new Set(starterCatalogForDiscover(apps.map((view) => view.app)).map((app: MarketplaceApp) => app.id));
    return apps.filter((view) => starterIds.has(view.application.id));
  }, [apps]);
  const catalogApps = useMemo(() => {
    if (catalogScope === 'all') {
      return apps;
    }
    return catalogScope === 'tested' ? apps.filter(view => view.app.review?.startupCheck) : starterCatalogApps;
  }, [apps, catalogScope, starterCatalogApps]);
  const sources = useMemo(() => {
    const projects = new Set(catalogApps.map(view => view.app.source).filter(Boolean));
    const downloads = new Set(catalogApps.flatMap(view => downloadSources(view.app)));
    return [
      ...(projects.size > 1 ? [...projects].sort() : []),
      ...(downloads.size > 1 ? [...downloads].sort().map(name => 'Download · ' + name) : []),
    ];
  }, [catalogApps]);
  const publishers = useMemo(() => [...new Set(catalogApps.flatMap(view => imagePublishers(view.app)))].sort(), [catalogApps]);
  const categories = useMemo(() => [...new Set(catalogApps.map(view => view.app.category).filter(Boolean))].sort(), [catalogApps]);
  const selectedPublisher = publishers.includes(publisher) ? publisher : '';
  const category = categories.includes(selectedCategory) ? selectedCategory : 'All';
  const selectedSource = sources.includes(source) ? source : '';
  const visibleApps = useMemo(() => marketplaceVisibleAppViews({
    views: catalogApps.filter(({ app }) => (!selectedPublisher || imagePublishers(app).includes(selectedPublisher))
      && (!selectedSource || app.source === selectedSource || downloadSources(app).some(name => 'Download · ' + name === selectedSource))),
    searchQuery,
    selectedCategory: category,
    sortBy,
    statusFilter,
  }) as DiscoverAppView[], [catalogApps, selectedSource, selectedPublisher, searchQuery, category, sortBy, statusFilter]);
  const detailView = useMemo(() => detailAppId ? apps.find((view) => view.application.id === detailAppId) ?? null : null, [apps, detailAppId]);
  const selectedView = useMemo(() => detailView ?? visibleApps.find((view) => view.application.id === selectedAppId) ?? visibleApps[0], [detailView, selectedAppId, visibleApps]);
  const selectedApp = selectedView?.app;
  const selectedApplication = selectedView?.application;
  const standardInstall = selectedApplication?.relationship === 'available'
    && selectedApplication.primaryAction.id === 'review_setup' && !selectedApplication.primaryAction.disabled;
  const canInstallCopy = selectedApplication?.availableActions.some(action => action.id === 'install_copy' && !action.disabled);
  const secondCopy = Boolean(secondCopyId && secondCopyId === selectedApplication?.id && canInstallCopy);
  const setupAnswers = useMemo(() => {
    if (!selectedView) return {};
    if (setupDraft?.appId === selectedView.application.id) return setupDraft.answers;
    return Object.fromEntries(selectedView.setupSchema.inputs.map(input => [input.id, input.defaultValue ?? '']));
  }, [selectedView, setupDraft]);
  const discoverError = appsQuery.data === null
    ? 'App information is incomplete. Refresh the catalog to try again.'
    : appsQuery.error ? apiErrorMessage(appsQuery.error) : '';

  function refreshDiscover() {
    return Promise.all([applicationState.refresh(), refetchApps(), catalogStatus.refetch()]);
  }

  const {
    progressError,
    retryProgress,
    backupJob,
    installJob,
    setBackupJob,
    activeInstalls,
  } = useDiscoverJobTracking(selectedApp?.id);

  const pendingAppIds = usePendingInstallIds();
  const selectedAppInstalling = Boolean(selectedApp && (pendingAppIds.has(selectedApp.id) || (installJob && !terminalJob(installJob))));
  const previewEnabled = (standardInstall || secondCopy) && (wideRailLayout || Boolean(detailView))
    && applicationState.freshness.isCurrent && !selectedAppInstalling;
  const installPreviewQuery = useDiscoverInstallPreviewQuery(selectedApp?.id ?? null, setupAnswers, previewEnabled);
  const candidate = previewEnabled && installPreviewQuery.isSuccess && !installPreviewQuery.isFetching ? installPreviewQuery.data : null;
  const policy = selectedView?.policy;
  const policyChanged = candidate && (candidate.policy?.source !== policy?.source
    || candidate.policy?.definitionDigest !== policy?.definitionDigest
    || candidate.policy?.hostArchitecture !== policy?.hostArchitecture
    || candidate.policy?.version !== policy?.version
    || (policy && (!policy.eligible || !candidate.policy?.eligible || policy.version !== selectedApp?.version))
    || (isRecipeSource(selectedApp?.source) && policy?.source !== selectedApp.source.toLowerCase()));
  const installPreview = policyChanged ? null : candidate;
  const previewError = policyChanged ? 'Catalog permissions changed. Refresh and review this app again.'
    : previewEnabled && installPreviewQuery.isError && !installPreviewQuery.isFetching ? apiErrorMessage(installPreviewQuery.error) : '';

  useEffect(() => {
    if (recoveryAppId && apps.some((view) => view.application.id === recoveryAppId)) {
      setSearchQuery('');
      setPublisher('');
      setSource('');
      setSelectedCategory('All');
      setSelectedAppId(recoveryAppId);
    }
  }, [apps, recoveryAppId]);

  useEffect(() => {
    if (detailAppId && apps.some((view) => view.application.id === detailAppId)) {
      setSelectedAppId(detailAppId);
    }
  }, [apps, detailAppId]);

  useEffect(() => {
    if (wideRailLayout) {
      setDetailsOpen(Boolean(detailView));
    }
  }, [detailView, wideRailLayout]);

  useEffect(() => {
    if (previousDetailAppIdRef.current && !detailAppId) {
      window.requestAnimationFrame(() => {
        window.scrollTo({ top: catalogScrollPositionRef.current });
        detailTriggerRef.current?.focus();
      });
    }
    previousDetailAppIdRef.current = detailAppId;
  }, [detailAppId]);

  useEffect(() => {
    if (!secondCopy) setSecondCopyId(null);
    if ((!standardInstall && !canInstallCopy) || settingsAppId !== selectedApp?.id) setSettingsAppId(null);
  }, [secondCopy, standardInstall, canInstallCopy, settingsAppId, selectedApp?.id]);

  useEffect(() => {
    if (setupDraft && setupDraft.appId !== selectedApp?.id) setSetupDraft(null);
  }, [selectedApp?.id, setupDraft]);

  async function installApp(appId = selectedApp?.id) {
    if (!appId) {
      return false;
    }
    if (!applicationState.freshness.isCurrent) {
      showActionNotification({ ok: false, severity: 'warning', title: 'App information needs refreshing', message: 'Refresh app information before reviewing or starting an install.' });
      return false;
    }
    if (selectedAppInstalling) return false;
    if (appId !== selectedApp?.id || !installPreview?.valid || !installPreview.planId) {
      showActionNotification({ ok: false, severity: 'warning', title: 'Review installation', message: installPreview?.blockingIssues[0]?.message || 'Wait for a successful installation check before confirming.' });
      return false;
    }
    try {
      const job = await installMutation.mutateAsync({
        appId,
        answers: setupAnswers,
        options: {
          planId: installPreview.planId,
          duplicateAcknowledged: secondCopy,
          communityAcknowledged: isRecipeSource(installPreview.policy?.source),
        },
      });
      showJobNotification(job);
      return true;
    } catch (error) {
      showActionErrorNotification(error, 'Install could not start');
      // Re-enabling the selected preview after the mutation requests a fresh plan.
      return false;
    }
  }

  async function createFirstBackup(appId: string, planId: string) {
    try {
      const job = await backupMutation.mutateAsync({ appId, planId });
      setBackupJob(job);
      showJobNotification(job);
    } catch (error) {
      showActionErrorNotification(error, 'Backup could not start');
      throw error;
    }
  }

  const selectedAppInstallLocked = !applicationState.freshness.isCurrent;
  const selectedAppHasSettings = Boolean(selectedView && hasCustomizations(selectedView.setupSchema, setupAnswers));
  const installStatusMessage = !applicationState.freshness.isCurrent
    ? 'Refresh app information before reviewing or starting an install.'
    : '';
  function openAppDetails(appId: string) {
    detailTriggerRef.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    catalogScrollPositionRef.current = window.scrollY;
    setSelectedAppId(appId);
    setDetailsOpen(true);
    setSearchParams(marketplaceSearchWithDetail(searchParams, appId));
  }

  function selectApp(appId: string) {
    if (wideRailLayout) {
      setSelectedAppId(appId);
      return;
    }
    openAppDetails(appId);
  }

  function closeAppDetails() {
    setDetailsOpen(false);
    setSearchParams(marketplaceSearchWithoutDetail(searchParams, Boolean(recoveryAppId)), { replace: true });
  }

  function reviewSecondCopy() {
    if (selectedApp) setSecondCopyId(selectedApp.id);
  }

  function changeSetupAnswers(nextAnswers: Record<string, unknown>) {
    if (!selectedApp) {
      return;
    }
    setSetupDraft({ appId: selectedApp.id, answers: nextAnswers });
  }

  if (!appsQuery.data) {
    return (
      discoverError || applicationState.freshness.phase === 'unavailable' ? (
        <PageShell>
          <DiscoverErrorState message={discoverError || 'Current app information is unavailable. Refresh it before installing apps.'} onRetry={() => void refreshDiscover().catch(() => {})} title="Discover catalog could not load" />
        </PageShell>
      ) : (
        <DiscoverLoadingState />
      )
    );
  }

  const installProps = selectedView && {
    installLocked: selectedAppInstallLocked,
    installStatusMessage,
    installing: selectedAppInstalling,
    queuedJob: installJob?.status === 'queued' ? installJob : undefined,
    queueNext: activeInstalls.size > 0,
    installPreview,
    previewError,
    onRequestPlan: () => { if (policyChanged) void refreshDiscover(); void installPreviewQuery.refetch(); },
    onInstall: () => installApp(selectedView.application.id),
    onOpenSettings: () => setSettingsAppId(selectedView.application.id),
    setupAnswers,
    setupSchema: selectedView.setupSchema,
    hasAppSettings: selectedAppHasSettings,
  };
  const controls = installProps && (standardInstall || selectedAppInstalling)
    ? <InstallControls {...installProps} app={selectedView.app} /> : null;

  return (
    <PageShell
      className="lg:h-[calc(100dvh-7.25rem)] lg:min-h-0"
      contained
      contentClassName="gap-3 overscroll-auto lg:h-full lg:min-h-0 lg:!overflow-hidden lg:overscroll-contain"
    >
      <DiscoverGuidedHeader
        source={catalogStatus.data}
        onCatalogChange={async (browse, appId) => {
          setSearchQuery('');
          setStatusFilter('all');
          setSelectedCategory('All');
          setPublisher('');
          setCatalogScope('all');
          setSource(browse);
          if (detailAppId) setSearchParams(marketplaceSearchWithoutDetail(searchParams, true));
          // Remove withdrawn listings before dropping their inventory entries.
          if (!browse) await refetchApps();
          await applicationState.refresh().catch(() => undefined);
          if (browse) await refetchApps();
          if (appId) {
            setSelectedAppId(appId);
            if (!wideRailLayout) openAppDetails(appId);
          }
        }}
        error={discoverError || (progressError ? 'Job progress could not refresh. This does not mean the operation failed.' : '')}
        lastRefreshAt={lastRefreshAt}
        onRefresh={() => void Promise.all([refreshDiscover(), retryProgress()]).catch(() => {})}
        refreshing={appsQuery.isFetching}
      />

      <ExtensionSlot
        className="shrink-0"
        extensionId="autark-pro"
        surface="discover.insights"
      />


      <ExtensionActionTarget actionId="review-app" className="flex min-h-0 flex-1 flex-col" routeId="discover">
        <section className="relative grid min-h-0 flex-1 grid-rows-[auto_minmax(0,1fr)] overflow-hidden rounded-2xl border border-sky-300/20 bg-slate-900 shadow-lg shadow-slate-950/20 xl:grid-cols-[12rem_minmax(0,1fr)_19rem] xl:grid-rows-1">
        <MarketplaceBrowseSidebar
          catalogScope={catalogScope}
          onCatalogScopeChange={scope => { setCatalogScope(scope); setSource(''); setPublisher(''); setSelectedCategory('All'); }}
          sources={sources}
          source={selectedSource}
          onSourceChange={setSource}
          categories={categories}
          publishers={publishers}
          publisher={selectedPublisher}
          onPublisherChange={setPublisher}
          category={category}
          onCategoryChange={setSelectedCategory}
        />

        <section className="flex min-h-0 flex-col border-b border-sky-300/15 xl:border-b-0">
          <MarketplaceCatalogToolbar
            onSearchChange={setSearchQuery}
            onSortChange={setSortBy}
            onStatusFilterChange={setStatusFilter}
            searchValue={searchQuery}
            sortBy={sortBy}
            statusFilter={statusFilter}
          />
          <MarketplaceAppList
            apps={visibleApps}
            activeInstalls={activeInstalls}
            pendingAppIds={pendingAppIds}
            onSelect={selectApp}
            selectedAppId={selectedView?.application.id ?? ''}
          />
        </section>

        {wideRailLayout && detailsOpen && (
          <button
            aria-label="Close app details backdrop"
            className="absolute inset-0 z-20 bg-slate-950/35 backdrop-blur-sm"
            onClick={closeAppDetails}
            type="button"
          />
        )}

        {wideRailLayout && selectedView && (
          <MarketplaceAppRail
            appView={selectedView}
            detailsOpen={detailsOpen}
            installControls={controls}
            installJob={selectedAppInstalling && installJob?.subjectId === selectedApp?.id ? installJob : null}
            onDetailsOpenChange={(open) => open ? openAppDetails(selectedView.application.id) : closeAppDetails()}
            onInstallSecondCopy={reviewSecondCopy}
          />
        )}
        </section>
      </ExtensionActionTarget>

      {selectedView && (standardInstall || canInstallCopy) && selectedAppHasSettings && (
        <MarketplaceAppSettingsDialog
          appName={selectedView.application.name}
          answers={setupAnswers}
          issues={installPreview?.blockingIssues}
          onAnswersChange={changeSetupAnswers}
          onOpenChange={open => { if (!open) setSettingsAppId(null); }}
          open={settingsAppId === selectedView.application.id}
          schema={selectedView.setupSchema}
        />
      )}

      {detailView && !wideRailLayout && (
        <MarketplaceAppDetail
          app={detailView.app}
          appView={detailView}
          backupJob={backupJob?.subjectId === detailView.application.id ? backupJob : null}
          installJob={installJob?.subjectId === detailView.application.id ? installJob : null}
          installLocked={selectedAppInstallLocked}
          installStatusMessage={installStatusMessage}
          installing={selectedAppInstalling}
          installedApp={detailView.application.relationship === 'managed' ? detailView.application : null}
          onBack={closeAppDetails}
          onCreateBackup={async (appId) => setBackupAppId(appId)}
          onInstallSecondCopy={reviewSecondCopy}
          installControls={controls}
        />
      )}

      {selectedView && secondCopy && installProps && (
        <InstallWizard
          {...installProps}
          app={selectedView.app}
          onOpenChange={open => { if (!open) setSecondCopyId(null); }}
          open={settingsAppId !== selectedView.application.id}
        />
      )}
      {backupAppId && <BackupReviewDialog request={{ scope: 'app', appId: backupAppId }} onClose={() => setBackupAppId(null)} onConfirm={(planId) => createFirstBackup(backupAppId, planId)} />}
    </PageShell>
  );
}

function CatalogFreshness({ source }: { source?: CatalogSourceStatus }) {
  if (!source || !source.state || source.state === 'disabled') return null;
  const cached = source.revision ? 'Using signed revision ' + source.revision + '.' : 'Community installs unavailable.';
  const expire = source.expiresAt ? ' Expires ' + new Date(source.expiresAt).toLocaleDateString() + '.' : '';
  const messages = {
    manual: 'Snapshot managed by the server.',
    pending: 'Checking for a signed release…',
    current: 'Signed revision ' + source.revision + '.' + expire,
    cached: 'Checking for updates. ' + cached + expire,
    rejected: 'Update rejected. ' + cached + expire,
    offline: 'Publisher unavailable. ' + cached + expire,
    expired: 'Saved revision expired. New Community installs are paused.',
  };
  const warning = ['offline', 'rejected', 'expired'].includes(source.state);
  return <p role="status" className={cn('mt-2 text-xs', warning ? 'text-app-status-warning-text' : 'text-slate-300')}>
    Community catalog · {messages[source.state]}{warning && ' Autark checks again hourly.'}
  </p>;
}

type CommunityChange = (browse: boolean) => Promise<void>;

function CommunityControl({ source, onChange }: { source: CatalogSourceStatus; onChange: CommunityChange }) {
  const [open, setOpen] = useState(false);
  const mutation = useConfigureCommunity();
  const enabled = source.state !== 'disabled';
  const usable = source.state === 'manual' || (source.revision && source.state !== 'expired');
  async function change(next: boolean) {
    const status = await mutation.mutateAsync(next).catch(() => null);
    if (!status) return;
    await onChange(next && !!status.revision);
    if (!next || status.state === 'current') setOpen(false);
  }

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild><ProjectDarkControlButton type="button">Community apps</ProjectDarkControlButton></DialogTrigger>
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>Community apps</DialogTitle>
          <DialogDescription>
            Browse third-party recipes at your own risk. A signature confirms where the catalog came from.
            Community apps do not carry Autark Verified support. Review permissions and keep your own backups.
          </DialogDescription>
        </DialogHeader>
        <p className="text-sm">{source.configurable
          ? 'Enabling checks GitHub now and hourly. Nothing installs automatically. Turning this off leaves installed apps and data in place.'
          : 'This catalog is controlled by the server configuration.'}</p>
        <CatalogFreshness source={source} />
        {mutation.isError && <p role="alert">Could not save this setting. Refresh Discover and try again.</p>}
        <div className="flex flex-wrap justify-end gap-2">
          {enabled && source.configurable && <ProjectDarkControlButton disabled={mutation.isPending} onClick={() => void change(false)}>Disable Community</ProjectDarkControlButton>}
          {source.configurable && source.state !== 'current' && <ProjectDarkControlButton disabled={mutation.isPending} onClick={() => void change(true)}>
            {mutation.isPending ? 'Saving…' : enabled ? 'Retry' : 'Enable Community'}
          </ProjectDarkControlButton>}
          {!!usable && <ProjectDarkControlButton disabled={mutation.isPending} onClick={() => { setOpen(false); void onChange(true); }}>Browse Community</ProjectDarkControlButton>}
        </div>
      </DialogContent>
    </Dialog>
  );
}

function DiscoverGuidedHeader({ onCatalogChange, error, lastRefreshAt, onRefresh, refreshing, source }: {
  source?: CatalogSourceStatus;
  onCatalogChange: (source: '' | 'Community' | 'Custom', appId?: string) => Promise<void>;
  error: string;
  lastRefreshAt: Date | null;
  onRefresh: () => void;
  refreshing: boolean;
}) {
  return (
    <header className="rounded-2xl border border-sky-300/15 bg-app-header-surface/90 p-3 text-slate-50 shadow-xl shadow-slate-950/20 sm:p-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex min-w-0 items-center gap-3">
          <span className="hidden size-10 shrink-0 place-items-center rounded-xl border border-cyan-300/35 bg-cyan-400/10 text-cyan-200 sm:grid">
            <Sparkles className="size-5" />
          </span>
          <h1 className="m-0 text-3xl font-semibold tracking-tight text-white sm:text-[2.1rem]">Discover</h1>
        </div>

        <div className="flex min-h-10 flex-wrap items-center gap-2">
          <ComposeDialog />
          <ComposeProjects />
          <CustomAppsDialog onChange={id => onCatalogChange(id ? 'Custom' : '', id)} />
          {source?.state && <CommunityControl source={source} onChange={browse => onCatalogChange(browse ? 'Community' : '')} />}
          <Dialog>
            <DialogTrigger asChild>
          <ProjectDarkControlButton aria-label="How installs work" className="border-sky-300/15 bg-slate-950/25 text-sky-100/70 hover:border-cyan-300/30 hover:bg-slate-950/40 hover:text-white" size="icon" type="button">
                <Info className="size-4" />
                <span className="sr-only">How installs work</span>
              </ProjectDarkControlButton>
            </DialogTrigger>
            <DialogContent className="border-sky-400/30 bg-slate-900 text-slate-50 shadow-xl shadow-slate-950/30 sm:max-w-lg">
              <DialogHeader>
                <DialogTitle>How Autark-OS installs apps</DialogTitle>
                <DialogDescription className="text-muted-foreground">
                  Autark-OS checks your settings automatically. You can queue more apps while one installs. Choose Customize first to change the defaults.
                </DialogDescription>
              </DialogHeader>
              <ol className="grid gap-3 text-sm text-slate-300">
                {['Pick an app that fits what you want to do.', 'Check who can open the app and how it will be backed up.', 'Choose Install or Add to queue. Follow progress or cancel a waiting install in Activity.', 'Open the app from My Apps and create a first restore point.'].map((step, index) => (
                  <li className="grid grid-cols-[28px_1fr] gap-3" key={step}>
                    <span className="grid size-7 place-items-center rounded-full border border-cyan-300/35 bg-cyan-400/10 text-xs font-bold text-cyan-200">{index + 1}</span>
                    <span className="leading-6">{step}</span>
                  </li>
                ))}
              </ol>
            </DialogContent>
          </Dialog>

          <RefreshStatus error={error} onRefresh={onRefresh} refreshing={refreshing} updatedAt={lastRefreshAt} />
        </div>
      </div>
      <CatalogFreshness source={source} />
    </header>
  );
}

const catalogOptions = [
  { value: 'starter', label: 'Starter apps' },
  { value: 'tested', label: 'Startup tested' },
  { value: 'all', label: 'All apps' },
];


function BrowseFilter({ label, value, options, onChange }: {
  label: string;
  value: string;
  options: { value: string; label: string }[];
  onChange: (value: string) => void;
}) {
  // Radix mounts even closed options for typeahead. Prepare them on keyboard focus or first open.
  const [ready, setReady] = useState(false);
  return (
    <Select value={value} onValueChange={onChange} onOpenChange={() => setReady(true)}>
      <SelectTrigger className="min-w-0 w-full [&>span]:truncate" aria-label={label} onFocus={() => setReady(true)}>
        <SelectValue>{options.find(option => option.value === value)?.label}</SelectValue>
      </SelectTrigger>
      {ready && <SelectContent>{options.map(option => (
        <SelectItem key={option.value} value={option.value}>{option.label}</SelectItem>
      ))}</SelectContent>}
    </Select>
  );
}

function MarketplaceBrowseSidebar({ publishers, publisher, onPublisherChange, categories, catalogScope, onCatalogScopeChange, category, onCategoryChange, sources, source, onSourceChange }: {
  publishers: string[];
  publisher: string;
  onPublisherChange: (publisher: string) => void;
  categories: string[];
  sources: string[];
  source: string;
  onSourceChange: (source: string) => void;
  catalogScope: string;
  onCatalogScopeChange: (scope: string) => void;
  category: string;
  onCategoryChange: (category: string) => void;
}) {
  return <aside className="grid min-h-0 grid-cols-2 gap-2 border-b border-border bg-app-surface p-3 md:grid-cols-4 xl:flex xl:flex-col xl:gap-3 xl:overflow-y-auto xl:border-b-0 xl:border-r">
    <p className="hidden text-xs font-semibold uppercase tracking-wide text-muted-foreground xl:block">Browse</p>
    <BrowseFilter label="Catalog" value={catalogScope} onChange={onCatalogScopeChange} options={catalogOptions} />
    <BrowseFilter label="Category" value={category} onChange={onCategoryChange} options={[{ value: 'All', label: 'All categories' }, ...categories.map(value => ({ value, label: value }))]} />
    {publishers.length > 1 && <BrowseFilter label="Publisher" value={publisher || '*'} onChange={value => onPublisherChange(value === '*' ? '' : value)}
      options={[{ value: '*', label: 'All publishers' }, ...publishers.map(value => ({ value, label: value }))]} />}
    {sources.length > 1 && <BrowseFilter label="Source" value={source || 'all'} onChange={value => onSourceChange(value === 'all' ? '' : value)}
      options={[{ value: 'all', label: 'All sources' }, ...sources.map(value => ({ value, label: value }))]} />}
    {catalogScope === 'all' && <p className="col-span-full text-xs text-muted-foreground">Includes advanced and experimental apps. Review each app’s support notes before installing.</p>}
  </aside>;
}

export default MarketplacePage;

function useDiscoverRailLayout() {
  const query = '(min-width: 1280px)';
  const [matches, setMatches] = useState(() => typeof window !== 'undefined' && window.matchMedia(query).matches);

  useEffect(() => {
    const mediaQuery = window.matchMedia(query);
    const update = () => setMatches(mediaQuery.matches);
    update();
    mediaQuery.addEventListener('change', update);
    return () => mediaQuery.removeEventListener('change', update);
  }, []);

  return matches;
}

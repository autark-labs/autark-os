import { isManagedApplication } from '@/repositories/applicationStateRepository.logic';
import betaScope from '@beta-scope';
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
  useDiscoverAppsQuery,
  useDiscoverBackupMutation,
  useDiscoverInstallMutation,
  useDiscoverInstallPreviewQuery,
  useDiscoverReadinessQuery,
} from '@/repositories/discoverRepository';
import { terminalJob } from '@/repositories/jobRepository';
import type { DiscoverAppView } from '@/types/discover';
import type { AutarkOsJob } from '@/types/jobs';
import type { MarketplaceApp } from '@/types/marketplace';
import { categories, type MarketplaceStatusFilter } from './extensions/MarketplacePage.constants';
import {
  START_HERE_DISMISSAL_KEY,
  defaultDiscoverAppId,
  marketplaceVisibleAppViews,
  readyCatalogForDiscover,
  starterCatalogForDiscover,
  shouldShowStartHereSection,
  starterAppsForMarketplace,
} from './extensions/MarketplacePage.logic';
import { MarketplaceAppDetail } from './MarketplaceAppDetail';
import { hasAppSpecificSetup, MarketplaceAppSettingsDialog } from './MarketplaceAppSettingsDialog';
import { MarketplaceAppList, MarketplaceCatalogToolbar } from './MarketplaceAppList';
import { MarketplaceAppRail } from './MarketplaceAppRail';
import { InstallWizard } from './MarketplaceInstallWizard';
import {
  marketplaceDetailId,
  marketplaceSearchWithDetail,
  marketplaceSearchWithoutDetail,
} from './extensions/MarketplacePage.detailRoute';
import { useDiscoverJobTracking } from './useDiscoverJobTracking';

type StarterRecommendation = {
  app: MarketplaceApp;
  installed: boolean;
  notes: string[];
  readiness: 'ready' | 'blocked' | 'review';
};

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
  const [selectedCategory, setSelectedCategory] = useState('All');
  const [selectedAppId, setSelectedAppId] = useState(defaultDiscoverAppId);
  const [sortBy, setSortBy] = useState('Recommended');
  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<MarketplaceStatusFilter>('all');
  const [catalogScope, setCatalogScope] = useState('starter');
  const [setupDraft, setSetupDraft] = useState<{ appId: string; answers: Record<string, unknown> } | null>(null);
  const [backupAppId, setBackupAppId] = useState<string | null>(null);
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [installReview, setInstallReview] = useState<{ appId: string; secondCopy: boolean } | null>(null);
  const [startHereDismissed, setStartHereDismissed] = useState(() => readStartHereDismissed());
  const detailTriggerRef = useRef<HTMLElement | null>(null);
  const catalogScrollPositionRef = useRef(0);
  const previousDetailAppIdRef = useRef<string | null>(null);
  const recoveryAppId = searchParams.get('app');
  const explicitDetailAppId = marketplaceDetailId(searchParams);
  const detailAppId = explicitDetailAppId ?? recoveryAppId;
  const appsQuery = useDiscoverAppsQuery(applicationState);
  const showStarterGuidance = catalogScope === 'starter' && !searchQuery.trim() && statusFilter === 'all';
  const { doctor, storage, onboarding, refetch: refetchReadiness } = useDiscoverReadinessQuery(showStarterGuidance);
  const installMutation = useDiscoverInstallMutation();
  const backupMutation = useDiscoverBackupMutation();
  const { refetch: refetchApps } = appsQuery;
  const apps = useMemo<DiscoverAppView[]>(() => appsQuery.data ?? [], [appsQuery.data]);
  const lastRefreshAt = appsQuery.dataUpdatedAt > 0 ? new Date(appsQuery.dataUpdatedAt) : null;
  const installedById = useMemo(() => new Map(apps
    .filter((view) => isManagedApplication(view.application))
    .map((view) => [view.application.id, view.application])), [apps]);
  const starterCatalogApps = useMemo(() => {
    const starterIds = new Set(starterCatalogForDiscover(apps.map((view) => view.app)).map((app: MarketplaceApp) => app.id));
    return apps.filter((view) => starterIds.has(view.application.id));
  }, [apps]);
  const readyCatalogApps = useMemo(() => {
    const safeIds = new Set(readyCatalogForDiscover(apps.map((view) => view.app)).map((app: MarketplaceApp) => app.id));
    return apps.filter((view) => safeIds.has(view.application.id));
  }, [apps]);
  const catalogApps = useMemo(() => {
    if (catalogScope === 'all') {
      return apps;
    }
    return catalogScope === 'ready' ? readyCatalogApps : starterCatalogApps;
  }, [apps, catalogScope, readyCatalogApps, starterCatalogApps]);
  const visibleApps = useMemo(() => marketplaceVisibleAppViews({
    views: catalogApps,
    searchQuery,
    selectedCategory,
    sortBy,
    statusFilter,
  }) as DiscoverAppView[], [catalogApps, searchQuery, selectedCategory, sortBy, statusFilter]);
  const detailView = useMemo(() => detailAppId ? apps.find((view) => view.application.id === detailAppId) ?? null : null, [apps, detailAppId]);
  const selectedView = useMemo(() => detailView ?? visibleApps.find((view) => view.application.id === selectedAppId) ?? visibleApps[0], [detailView, selectedAppId, visibleApps]);
  const selectedApp = selectedView?.app;
  const selectedApplication = selectedView?.application;
  const installReviewOpen = Boolean(installReview && selectedApplication?.id === installReview.appId && (
    installReview.secondCopy
      ? selectedApplication.availableActions.some(action => action.id === 'install_copy' && !action.disabled)
      : selectedApplication.relationship === 'available' && !selectedApplication.primaryAction.disabled
  ));
  const setupAnswers = useMemo(() => {
    if (!selectedView) return {};
    if (setupDraft?.appId === selectedView.application.id) return setupDraft.answers;
    return Object.fromEntries(selectedView.setupSchema.inputs.map(input => [input.id, input.defaultValue ?? '']));
  }, [selectedView, setupDraft]);
  const previewEnabled = installReviewOpen && applicationState.freshness.isCurrent;
  const installPreviewQuery = useDiscoverInstallPreviewQuery(selectedApp?.id ?? null, setupAnswers, previewEnabled);
  const installPreview = previewEnabled && installPreviewQuery.isSuccess && !installPreviewQuery.isFetching ? installPreviewQuery.data : null;
  const previewError = installPreviewQuery.isError && !installPreviewQuery.isFetching ? apiErrorMessage(installPreviewQuery.error) : '';

  const discoverError = appsQuery.data === null
    ? 'App information is incomplete. Refresh the catalog to try again.'
    : appsQuery.error ? apiErrorMessage(appsQuery.error) : '';

  function refreshDiscover() {
    return Promise.all([applicationState.refresh(), refetchApps(), refetchReadiness()]);
  }

  const {
    progressError,
    retryProgress,
    backupJob,
    installJob,
    setBackupJob,
    setInstallJob,
  } = useDiscoverJobTracking({
    onInstallSubjectRecovered: setSelectedAppId,
  });

  useEffect(() => {
    if (recoveryAppId && apps.some((view) => view.application.id === recoveryAppId)) {
      setSearchQuery('');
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
    if (!installReviewOpen) setInstallReview(null);
  }, [installReviewOpen]);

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
    const app = apps.find((candidate) => candidate.application.id === appId);
    if (appId !== selectedApp?.id || !installPreview?.valid || !installPreview.planId) {
      showActionNotification({ ok: false, severity: 'warning', title: 'Review installation', message: installPreview?.blockingIssues[0]?.message || 'Wait for a successful installation check before confirming.' });
      return false;
    }
    if (installJob && !terminalJob(installJob) && installJob.subjectId !== appId) {
      showActionNotification({ ok: false, severity: 'info', title: 'An install is already running', message: `${appNameForJob(installJob, apps)} is installing. Finish that install before starting ${app?.application.name || appId}.` });
      return false;
    }
    try {
      const job = await installMutation.mutateAsync({
        appId,
        answers: setupAnswers,
        options: {
          planId: installPreview.planId,
          duplicateAcknowledged: installReview?.secondCopy === true,
        },
      });
      setInstallJob(job);
      showJobNotification(job);
      return true;
    } catch (error) {
      showActionErrorNotification(error, 'Install could not start');
      void installPreviewQuery.refetch();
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

  const activeInstallAppId = installMutation.isPending ? installMutation.variables.appId
    : installJob && !terminalJob(installJob) ? installJob.subjectId : null;
  const selectedAppInstalling = Boolean(activeInstallAppId && activeInstallAppId === selectedApp?.id);
  const selectedAppInstallLocked = !applicationState.freshness.isCurrent
    || Boolean(activeInstallAppId && activeInstallAppId !== selectedApp?.id);
  const selectedAppHasSettings = hasAppSpecificSetup(selectedView?.setupSchema ?? { appId: '', version: 1, inputs: [] }, setupAnswers);
  const installStatusMessage = !applicationState.freshness.isCurrent
    ? 'Refresh app information before reviewing or starting an install.'
    : selectedAppInstallLocked && activeInstallAppId
      ? `${apps.find(view => view.application.id === activeInstallAppId)?.application.name || activeInstallAppId} is installing. Finish that install before starting another app.`
      : '';
  const starterRecommendations = useMemo(
    () => showStarterGuidance && apps.length ? starterAppsForMarketplace(apps.map((view) => view.app), onboarding?.recommendedApps ?? [], installedById, doctor ?? null, storage ?? null) as StarterRecommendation[] : [],
    [apps, doctor, installedById, onboarding?.recommendedApps, showStarterGuidance, storage],
  );
  const showStartHere = shouldShowStartHereSection(starterRecommendations, startHereDismissed);
  const starterRecommendation = useMemo(
    () => starterRecommendations.find((recommendation) => !recommendation.installed) ?? null,
    [starterRecommendations],
  );
  const starterGuidanceVisible = Boolean(showStartHere && starterRecommendation);
  const canRestoreStarterGuidance = Boolean(startHereDismissed && starterRecommendation);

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

  function openInstallReview() {
    if (selectedApp) setInstallReview({ appId: selectedApp.id, secondCopy: false });
  }

  function reviewSecondCopy() {
    if (selectedApp) setInstallReview({ appId: selectedApp.id, secondCopy: true });
  }

  function changeSetupAnswers(nextAnswers: Record<string, unknown>) {
    if (!selectedApp) {
      return;
    }
    setSetupDraft({ appId: selectedApp.id, answers: nextAnswers });
  }

  function dismissStartHere() {
    setStartHereDismissed(true);
    window.localStorage.setItem(START_HERE_DISMISSAL_KEY, 'true');
  }

  function restoreStartHere() {
    setStartHereDismissed(false);
    window.localStorage.removeItem(START_HERE_DISMISSAL_KEY);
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

  return (
    <PageShell
      className="lg:h-[calc(100dvh-7.25rem)] lg:min-h-0"
      contained
      contentClassName="gap-3 overscroll-auto lg:h-full lg:min-h-0 lg:!overflow-hidden lg:overscroll-contain"
    >
      <DiscoverGuidedHeader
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
          onCatalogScopeChange={setCatalogScope}
          category={selectedCategory}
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
            installingAppId={installJob && !terminalJob(installJob) ? installJob.subjectId ?? null : null}
            onRestoreStarterGuidance={canRestoreStarterGuidance ? restoreStartHere : undefined}
            onSelect={selectApp}
            selectedAppId={selectedView?.application.id ?? ''}
            starterGuidance={starterGuidanceVisible && starterRecommendation ? {
              appName: starterRecommendation.app.name,
              detail: betaScope.apps.find((app) => app.id === starterRecommendation.app.id)?.detail ?? starterRecommendation.app.description,
              onDismiss: dismissStartHere,
              onReview: () => openAppDetails(starterRecommendation.app.id),
            } : null}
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
            hasAppSettings={selectedAppHasSettings}
            installLocked={selectedAppInstallLocked}
            installStatusMessage={installStatusMessage}
            installing={selectedAppInstalling}
            onConfigureSettings={() => setSettingsOpen(true)}
            onDetailsOpenChange={(open) => open ? openAppDetails(selectedView.application.id) : closeAppDetails()}
            onInstallSecondCopy={reviewSecondCopy}
            onReviewInstall={openInstallReview}
          />
        )}
        </section>
      </ExtensionActionTarget>

      {selectedView && selectedAppHasSettings && (
        <MarketplaceAppSettingsDialog
          appName={selectedView.application.name}
          answers={setupAnswers}
          issues={installPreviewQuery.data?.blockingIssues}
          onAnswersChange={changeSetupAnswers}
          onOpenChange={setSettingsOpen}
          open={settingsOpen}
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
          onReviewInstall={openInstallReview}
          onOpenSettings={() => setSettingsOpen(true)}
          hasAppSettings={selectedAppHasSettings}
        />
      )}

      {selectedView && selectedView.application.relationship !== 'managed' && (
        <InstallWizard
          app={selectedView.app}
          hasAppSettings={selectedAppHasSettings}
          installLocked={selectedAppInstallLocked}
          installPreview={installPreview}
          previewError={previewError}
          onRequestPlan={() => { void installPreviewQuery.refetch(); }}
          installStatusMessage={installStatusMessage}
          installing={selectedAppInstalling}
          onInstall={() => installApp(selectedView.application.id)}
          onOpenChange={open => { if (!open) setInstallReview(null); }}
          onOpenSettings={() => setSettingsOpen(true)}
          open={installReviewOpen}
          setupAnswers={setupAnswers}
          setupSchema={selectedView.setupSchema}
        />
      )}
      {backupAppId && <BackupReviewDialog request={{ scope: 'app', appId: backupAppId }} onClose={() => setBackupAppId(null)} onConfirm={(planId) => createFirstBackup(backupAppId, planId)} />}
    </PageShell>
  );
}

function DiscoverGuidedHeader({ error, lastRefreshAt, onRefresh, refreshing }: {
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
                  Autark-OS shows a plan before anything changes, then prepares the app with managed storage, local access, health checks, and backup defaults.
                </DialogDescription>
              </DialogHeader>
              <ol className="grid gap-3 text-sm text-slate-300">
                {['Pick an app that fits what you want to do.', 'Review setup choices and any host readiness notes.', 'Confirm the install plan before Autark-OS changes this server.', 'Open the app from My Apps and create a first restore point.'].map((step, index) => (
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

    </header>
  );
}

const catalogOptions = [
  { value: 'starter', label: 'Starter apps' },
  { value: 'ready', label: 'Ready apps' },
  { value: 'all', label: 'All apps' },
];
const categoryOptions = categories.map(value => ({ value, label: value === 'All' ? 'All categories' : value }));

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
      <SelectTrigger aria-label={label} onFocus={() => setReady(true)}>
        <SelectValue>{options.find(option => option.value === value)?.label}</SelectValue>
      </SelectTrigger>
      {ready && <SelectContent>{options.map(option => (
        <SelectItem key={option.value} value={option.value}>{option.label}</SelectItem>
      ))}</SelectContent>}
    </Select>
  );
}

function MarketplaceBrowseSidebar({ catalogScope, onCatalogScopeChange, category, onCategoryChange }: {
  catalogScope: string;
  onCatalogScopeChange: (scope: string) => void;
  category: string;
  onCategoryChange: (category: string) => void;
}) {
  return <aside className="flex min-h-0 flex-col gap-3 border-b border-border bg-app-surface p-3 xl:border-b-0 xl:border-r">
    <p className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Browse</p>
    <BrowseFilter label="Catalog" value={catalogScope} onChange={onCatalogScopeChange} options={catalogOptions} />
    <BrowseFilter label="Category" value={category} onChange={onCategoryChange} options={categoryOptions} />
    {catalogScope === 'all' && <p className="text-xs text-muted-foreground">Includes advanced and experimental apps. Review each app’s support notes before installing.</p>}
  </aside>;
}

export default MarketplacePage;

function readStartHereDismissed() {
  if (typeof window === 'undefined') {
    return false;
  }
  return window.localStorage.getItem(START_HERE_DISMISSAL_KEY) === 'true';
}

function appNameForJob(job: AutarkOsJob, apps: DiscoverAppView[]) {
  return apps.find((view) => view.application.id === job.subjectId)?.application.name || job.subjectId || 'this app';
}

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

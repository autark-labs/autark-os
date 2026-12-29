import { ArrowRight, Settings2, X } from 'lucide-react';
import { AppBrowserLink } from '@/components/autark-os/AppBrowserLink';
import { JobProgress } from '@/components/autark-os/JobProgress';
import type { AutarkOsJob } from '@/types/jobs';
import { applicationOpenUrl } from '@/repositories/applicationStateRepository.logic';
import { type ReactNode, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { StatusBadge } from '@/components/autark-os/StatusBadge';
import { ProjectDarkControlButton, ProjectPrimaryButton, ProjectWarningButton } from '@/components/primitives/ProjectButtons';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { cn } from '@/lib/utils';
import type { DiscoverAppView } from '@/types/discover';
import { MarketplaceAppDetailsCard } from './MarketplaceAppInformation';
import { marketplacePrimaryRoute } from './extensions/MarketplacePage.logic';
import { AppImage, marketplaceStatusTone, SupportBadge } from './MarketplacePage.shared';
import { DuplicateInstallWarningDialog } from './DuplicateInstallWarningDialog';

type MarketplaceAppRailProps = {
  appView: DiscoverAppView;
  detailsOpen: boolean;
  installControls: ReactNode;
  installJob: AutarkOsJob | null;
  onDetailsOpenChange: (open: boolean) => void;
  onInstallSecondCopy: () => void;
};

export function MarketplaceAppRail({ appView, detailsOpen, installControls, installJob, onDetailsOpenChange, onInstallSecondCopy }: MarketplaceAppRailProps) {
  const detailsPanelRef = useRef<HTMLElement | null>(null);
  const application = appView.application;

  useEffect(() => {
    const detailsPanel = detailsPanelRef.current;
    if (!detailsPanel) {
      return;
    }
    if (detailsOpen) {
      detailsPanel.removeAttribute('inert');
      return;
    }
    detailsPanel.setAttribute('inert', '');
  }, [detailsOpen]);

  useEffect(() => {
    if (!detailsOpen) {
      return undefined;
    }

    const handlePointerDown = (event: PointerEvent) => {
      const target = event.target;
      if (!(target instanceof Node) || detailsPanelRef.current?.contains(target)) {
        return;
      }
      // Keep the selected app mounted until its action's click handler runs.
      if (target instanceof Element && target.closest('button, a, details')?.closest('[aria-label="Selected Discover app"]')) {
        return;
      }
      if (target instanceof Element && target.closest('[data-slot="select-content"], [data-slot="dialog-content"], [data-slot="dialog-overlay"]')) {
        return;
      }

      onDetailsOpenChange(false);
    };

    document.addEventListener('pointerdown', handlePointerDown, true);
    return () => {
      document.removeEventListener('pointerdown', handlePointerDown, true);
    };
  }, [detailsOpen, onDetailsOpenChange]);

  return (
    <aside aria-label="Selected Discover app" className="relative z-30 hidden min-h-0 border-l border-sky-300/15 bg-slate-950/20 p-3 xl:block">
      <div className="relative z-30 h-full" onPointerDown={(event) => event.stopPropagation()}>
        <div aria-hidden={!detailsOpen} className="pointer-events-none absolute inset-y-0 right-0 z-20 w-[59.5rem] overflow-hidden">
          <MarketplaceAppDetailsPopover
            appView={appView}
            onClose={() => onDetailsOpenChange(false)}
            onInstallSecondCopy={onInstallSecondCopy}
            open={detailsOpen}
            onPanelRef={(panel) => {
              detailsPanelRef.current = panel;
            }}
          />
        </div>

        <section
          className={cn(
            'relative z-30 h-full overflow-y-auto rounded-2xl border border-sky-300/20 bg-slate-900 text-slate-50 shadow-lg shadow-slate-950/20 transition-[border-radius,box-shadow] duration-200 ease-out',
            detailsOpen && 'rounded-l-none shadow-2xl shadow-cyan-950/50',
          )}
        >
          <AppImage app={appView.app} presentation="artwork" className="h-32" />
          <div className="p-4">
            <div className="flex min-w-0 items-start gap-3">
              <div className="min-w-0 flex-1">
                <p className="text-xs text-sky-100/60">{application.category}</p>
                <h3 className="mt-1 line-clamp-2 break-words text-lg font-semibold leading-6 text-white">{application.name}</h3>
              </div>
              <StatusBadge className="shrink-0" tone={marketplaceStatusTone(application.statusTone)}>{application.relationshipLabel}</StatusBadge>
            </div>

            <p className="mt-3 line-clamp-2 text-sm leading-6 text-sky-100/70">{application.description}</p>

            {installControls ? <div className="mt-4">{installControls}</div> : <RailPrimaryAction appView={appView} />}
            {installJob && <JobProgress compact className="mt-3" job={installJob} subjectLabel={application.name} />}

            <div className="mt-2 grid gap-2">
              <ProjectDarkControlButton className="h-8 px-2 text-xs" data-discover-details-toggle onClick={() => onDetailsOpenChange(!detailsOpen)} type="button">
                {detailsOpen ? <X className="size-3.5" /> : <Settings2 className="size-3.5" />}
                {detailsOpen ? 'Close details' : 'App details'}
              </ProjectDarkControlButton>
            </div>

            {/* <MarketplaceAppDetailsCard app={appView.app} className="mt-3" compact /> */}
          </div>
        </section>
      </div>
    </aside>
  );
}

function MarketplaceAppDetailsPopover({ appView, onClose, onInstallSecondCopy, onPanelRef, open }: { appView: DiscoverAppView; onClose: () => void; onInstallSecondCopy: () => void; onPanelRef: (panel: HTMLElement | null) => void; open: boolean }) {
  const [tab, setTab] = useState('overview');
  const [duplicateWarningOpen, setDuplicateWarningOpen] = useState(false);
  const application = appView.application;
  const reviewExistingHref = marketplacePrimaryRoute(appView);

  useEffect(() => {
    setTab('overview');
  }, [application.id]);

  return (
    <section
      aria-hidden={!open}
      aria-label="Discover app details"
      className={cn(
        'pointer-events-auto absolute right-[calc(17.5rem-1px)] top-0 flex h-full w-[42rem] max-w-[calc(100vw-24rem)] flex-col overflow-hidden rounded-l-2xl border border-r-0 bg-slate-900 text-slate-50 transition-transform duration-300 ease-out motion-reduce:transition-none',
        open
          ? 'translate-x-0 border-sky-300/30 shadow-2xl shadow-slate-950/40'
          : 'pointer-events-none translate-x-[calc(100%+19rem)] border-transparent shadow-none',
      )}
      ref={onPanelRef}
    >
      <div className="flex items-start justify-between gap-3 border-b border-sky-300/15 px-4 py-3">
        <div>
          <p className="text-sm font-semibold text-white">App details</p>
          <p className="mt-1 text-xs leading-5 text-sky-100/60">Everything you need to evaluate {application.name} before installing it.</p>
        </div>
        <ProjectDarkControlButton aria-label="Close app details" onClick={onClose} size="icon" type="button">
          <X className="size-4" />
        </ProjectDarkControlButton>
      </div>

      <Tabs className="flex min-h-0 flex-1 flex-col" onValueChange={setTab} value={tab}>
        <TabsList className="w-full justify-start overflow-x-auto rounded-none border-b border-sky-300/15 bg-slate-900 px-3 py-2" variant="line">
          <TabsTrigger className="shrink-0 px-3 py-2 text-sky-100/60 data-active:text-white" value="overview">Overview</TabsTrigger>
          <TabsTrigger className="shrink-0 px-3 py-2 text-sky-100/60 data-active:text-white" value="details">Details</TabsTrigger>
        </TabsList>

        <div className="min-h-0 flex-1 overflow-y-auto p-4">
          <TabsContent className="mt-0 grid gap-4" value="overview">
            <div className="flex min-w-0 items-start gap-3">
              <AppImage app={appView.app} size="large" />
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-2">
                  <StatusBadge tone={marketplaceStatusTone(application.statusTone)}>{application.relationshipLabel}</StatusBadge>
                  <SupportBadge level={appView.policy?.verified ? 'Autark Verified' : appView.app.supportLevel} />
                </div>
                <p className="mt-2 text-sm leading-6 text-sky-100/70">{appView.app.plainLanguage}</p>
              </div>
            </div>
            <div className="grid gap-3 sm:grid-cols-2">
              <AppFactList items={appView.app.highlights} title="Key features" />
              <AppFactList items={appView.app.bestFor} title="Best for" />
            </div>
            {application.availableActions.some((action) => action.id === 'install_copy' && !action.disabled) && (
              <ProjectDarkControlButton className="w-fit" onClick={() => setDuplicateWarningOpen(true)} type="button">
                Install second copy
              </ProjectDarkControlButton>
            )}
          </TabsContent>

          <TabsContent className="mt-0" value="details">
            <MarketplaceAppDetailsCard app={appView.app} policy={appView.policy} />
          </TabsContent>
        </div>
      </Tabs>

      <DuplicateInstallWarningDialog appName={application.name} onInstallCopy={onInstallSecondCopy} onOpenChange={setDuplicateWarningOpen} open={duplicateWarningOpen} reviewHref={reviewExistingHref} />
    </section>
  );
}

function AppFactList({ items, title }: { items: string[]; title: string }) {
  if (!items.length) return null;
  return (
    <section className="rounded-xl border border-sky-300/15 bg-slate-950/30 p-4">
      <h4 className="font-semibold text-white">{title}</h4>
      <ul className="mt-2 grid gap-1.5 text-sm leading-5 text-sky-100/70">
        {items.map((item) => <li className="flex gap-2" key={item}><span aria-hidden="true" className="mt-2 size-1 shrink-0 rounded-full bg-cyan-300" />{item}</li>)}
      </ul>
    </section>
  );
}

function RailPrimaryAction({ appView }: { appView: DiscoverAppView }) {
  const { application } = appView;
  const actionRoute = marketplacePrimaryRoute(appView);
  const openUrl = application.relationship === 'managed' ? applicationOpenUrl(application) : null;
  const actionLabel = application.primaryAction.id === 'manage' ? 'View in My Apps' : application.primaryAction.label;
  const needsAttention = ['warning', 'observed', 'danger'].includes(application.statusTone);
  const ButtonComponent = needsAttention ? ProjectWarningButton : ProjectPrimaryButton;

  if (actionRoute && !application.primaryAction.disabled) {
    const RouteButton = openUrl ? ProjectDarkControlButton : ButtonComponent;
    return (
      <div className="mt-4 grid gap-2">
        {openUrl && <ProjectPrimaryButton asChild>
          <AppBrowserLink href={openUrl} rel="noreferrer" target="_blank">Open {application.name}</AppBrowserLink>
        </ProjectPrimaryButton>}
        <RouteButton asChild>
          <Link to={actionRoute}>{actionLabel}<ArrowRight className="size-4" /></Link>
        </RouteButton>
      </div>
    );
  }

  return (
    <DisabledAction className="mt-4 w-full" disabled reason={application.primaryAction.reason || 'This app action is unavailable.'}>
      <ButtonComponent className="w-full" disabled type="button">{actionLabel}</ButtonComponent>
    </DisabledAction>
  );
}

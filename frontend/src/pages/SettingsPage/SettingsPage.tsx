import { useCallback, useEffect, useMemo, useState, type MouseEvent, type ReactNode } from 'react';
import { Loader2, RefreshCw, X } from 'lucide-react';
import { ContextChip } from '@/components/autark-os/ContextChip';
import { Button } from '@/components/ui/button';
import { ApplicationStateNotice } from '@/components/autark-os/ApplicationStateNotice';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { PageLoadingState } from '@/components/autark-os/PageLoadingState';
import { PageShell } from '@/components/layout/PageShell';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { ProjectDarkControlButton, ProjectLightControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import '@/components/autark-os/project-surface.css';
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { cn } from '@/lib/utils';
import { SettingsPanelBySection } from './SettingsPage.panels';
import {
  defaultSettingsGroup,
  sectionsForGroup,
  settingsGroups as topLevelSettingsGroups,
  type SettingsGroupId,
} from './SettingsPage.sections';
import { useSettingsPageController } from './useSettingsPageController';

function SettingsLoadingState() {
  return (
    <PageShell>
      <PageLoadingState model={{ description: 'Reading appliance preferences, setup checks, and app defaults.', title: 'Loading settings' }} />
    </PageShell>
  );
}

function SettingsErrorState({ actionLabel = 'Retry', message, onAction, title }: { actionLabel?: string; message: string; onAction: () => void; title: string }) {
  return <PageLoadError model={{ actionLabel, message, title }} onRetry={onAction} />;
}

/** Composes the Settings controller, navigation, and typed section panels. */
function SettingsPage({
  initialGroup,
  onRequestClose,
  onRequestDismiss,
}: {
  initialGroup: SettingsGroupId;
  onRequestClose: () => void;
  onRequestDismiss: (requestDismiss: () => void) => void;
}) {
  const {
    activeGroup,
    appState,
    confirmRefresh,
    continueNavigation,
    copy,
    copied,
    doctor,
    draft,
    dirty,
    load,
    loadError,
    loading,
    pendingNavigation,
    refreshConfirmationOpen,
    refreshing,
    requestRefresh,
    save,
    saveError,
    saving,
    setActiveGroup,
    setPendingNavigation,
    setRefreshConfirmationOpen,
    state,
    updateDraft,
  } = useSettingsPageController();
  const [closeConfirmationOpen, setCloseConfirmationOpen] = useState(false);

  const requiredChecks = useMemo(
    () => state.setup?.checks?.filter((check) => ['runtime-privileges', 'runtime-root', 'docker', 'tailscale'].includes(check.id)) ?? [],
    [state.setup],
  );
  const advancedChecks = useMemo(
    () => state.setup?.checks?.filter((check) => !requiredChecks.includes(check)) ?? [],
    [requiredChecks, state.setup],
  );
  const activeGroupId = defaultSettingsGroup(activeGroup);
  const activeGroupMeta = topLevelSettingsGroups.find((group) => group.id === activeGroupId) || topLevelSettingsGroups[0];

  useEffect(() => {
    setActiveGroup(initialGroup);
  }, [initialGroup, setActiveGroup]);

  const requestClose = useCallback(() => {
    if (dirty) {
      setCloseConfirmationOpen(true);
      return;
    }
    onRequestClose();
  }, [dirty, onRequestClose]);

  useEffect(() => {
    onRequestDismiss(requestClose);
  }, [onRequestDismiss, requestClose]);

  const saveAndClose = async () => {
    if (await save()) {
      setCloseConfirmationOpen(false);
      onRequestClose();
    }
  };

  if (loading) return <SettingsLoadingState />;

  if (!draft) {
    return (
      <PageShell>
        <SettingsErrorState actionLabel="Try again" message={loadError || 'Autark-OS could not load settings.'} onAction={() => void load()} title="Settings are unavailable" />
      </PageShell>
    );
  }

  const guardNavigation = (event: MouseEvent<HTMLDivElement>) => {
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    const link = event.target instanceof Element ? event.target.closest<HTMLAnchorElement>('a[href]') : null;
    if (!link || link.target || link.hasAttribute('download') || link.origin !== window.location.origin) return;
    if (dirty) {
      event.preventDefault();
      setPendingNavigation(link.pathname + link.search + link.hash);
    } else {
      onRequestClose();
    }
  };

  const activePanelContent = (
    <div className="grid gap-5" onClickCapture={guardNavigation}>
      {sectionsForGroup(activeGroupId).map((sectionId) => (
        <SettingsPanelBySection
          advancedChecks={advancedChecks}
          apps={appState.freshness.hasUsableData && appState.freshness.phase !== 'stale' ? appState.installedProjects : null}
          copied={copied}
          doctor={doctor}
          draft={draft}
          key={sectionId}
          metrics={state.metrics}
          onCopy={copy}
          onUpdate={updateDraft}
          requiredChecks={requiredChecks}
          sectionId={sectionId}
          setup={state.setup}
          version={state.version}
        />
      ))}
    </div>
  );

  return (
    <PageShell contained className="min-h-0 flex-1 bg-transparent text-slate-900" contentClassName="min-h-0 !gap-0 !overflow-hidden !p-0">
      <ExtensionActionTarget actionId="review-pro" className="flex min-h-0 flex-1" routeId="settings">
        <SettingsWorkbench
          activeGroupId={activeGroupId}
          activeGroupMeta={activeGroupMeta}
          activePanelContent={activePanelContent}
          dirty={dirty}
          loadError={loadError}
          onRequestClose={requestClose}
          onRequestRefresh={requestRefresh}
          onSave={() => void save()}
          onSelectGroup={setActiveGroup}
          refreshing={refreshing}
          saveError={saveError}
          saving={saving}
        />
      </ExtensionActionTarget>

      <AlertDialog open={refreshConfirmationOpen} onOpenChange={setRefreshConfirmationOpen}>
        <AlertDialogContent className="border-orange-400/30 bg-slate-950 text-slate-100">
          <AlertDialogHeader>
            <AlertDialogTitle>Discard unsaved changes?</AlertDialogTitle>
            <AlertDialogDescription className="text-slate-400">Refreshing reloads saved settings and discards unsaved edits.</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel disabled={refreshing}>Keep editing</AlertDialogCancel>
            <AlertDialogAction className="bg-orange-500 text-white hover:bg-orange-400" disabled={refreshing} onClick={confirmRefresh}>Discard and refresh</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      <AlertDialog open={Boolean(pendingNavigation)} onOpenChange={(open) => !open && setPendingNavigation(null)}>
        <AlertDialogContent className="border-orange-400/30 bg-slate-950 text-slate-100">
          <AlertDialogHeader>
            <AlertDialogTitle>Leave without saving?</AlertDialogTitle>
            <AlertDialogDescription className="text-slate-400">Your settings edits have not been saved.</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Keep editing</AlertDialogCancel>
            <AlertDialogAction className="bg-orange-500 text-white hover:bg-orange-400" onClick={() => { continueNavigation(); onRequestClose(); }}>Discard and leave</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
      <AlertDialog open={closeConfirmationOpen} onOpenChange={setCloseConfirmationOpen}>
        <AlertDialogContent className="border-orange-400/30 bg-slate-950 text-slate-100 sm:!max-w-lg">
          <AlertDialogHeader>
            <AlertDialogTitle>Save settings before closing?</AlertDialogTitle>
            <AlertDialogDescription className="text-slate-400">Your settings edits have not been saved.</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Keep editing</AlertDialogCancel>
            <ProjectDarkControlButton onClick={() => { setCloseConfirmationOpen(false); onRequestClose(); }} type="button">Discard changes</ProjectDarkControlButton>
            <ProjectPrimaryButton disabled={saving} onClick={() => void saveAndClose()} type="button">{saving ? 'Saving' : 'Save and close'}</ProjectPrimaryButton>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </PageShell>
  );
}

function SettingsFeedback({ dirty, loadError, saveError, onRefresh }: { dirty: boolean; loadError: string | null; saveError: string | null; onRefresh: () => void }) {
  return <ContextChip className={cn('max-w-32 px-2 max-sm:max-w-24',
    saveError ? 'border-red-200 bg-red-50 text-red-800 hover:bg-red-100' :
      dirty || loadError ? 'border-amber-200 bg-amber-50 text-amber-900 hover:bg-amber-100' :
        'border-transparent bg-transparent text-slate-600 hover:bg-slate-200')} label={saveError ? 'Save failed' : loadError ? 'Refresh paused' : dirty ? 'Unsaved changes' : 'Saved'} title="Settings / Current status" tone={saveError ? 'danger' : loadError || dirty ? 'warning' : 'muted'}>
    <p>{saveError ? `${saveError} Your edits are still here. Use Save changes to retry.` : dirty ? 'Your edits have not been saved yet.' : 'Settings are saved.'}</p>
    {loadError && <><p>{loadError}</p><Button onClick={onRefresh} size="sm" type="button">Refresh settings</Button></>}
  </ContextChip>;
}

function SettingsWorkbench({
  activeGroupId,
  activeGroupMeta,
  activePanelContent,
  dirty,
  loadError,
  onRequestClose,
  onRequestRefresh,
  onSave,
  onSelectGroup,
  refreshing,
  saveError,
  saving,
}: {
  activeGroupId: SettingsGroupId;
  activeGroupMeta: (typeof topLevelSettingsGroups)[number];
  activePanelContent: ReactNode;
  dirty: boolean;
  loadError: string | null;
  onRequestClose: () => void;
  onRequestRefresh: () => void;
  onSave: () => void;
  onSelectGroup: (group: SettingsGroupId) => void;
  refreshing: boolean;
  saveError: string | null;
  saving: boolean;
}) {
  return (
    <section aria-label="Autark-OS settings" className="flex min-h-0 min-w-0 flex-1 flex-col">
      <header className="shrink-0 px-4 pt-4 sm:px-6 sm:pt-5">
        <div className="flex items-center gap-1 sm:gap-2">
          <h1 className="mr-auto text-xl font-bold tracking-tight sm:text-2xl"><span className="sr-only">Appliance </span>Settings</h1>
          <SettingsFeedback dirty={dirty} loadError={loadError} saveError={saveError} onRefresh={onRequestRefresh} />
          <DisabledAction disabled={refreshing || saving} reason={saving ? 'Wait for the current save to finish.' : 'Settings are already refreshing.'}>
            <Button aria-label="Refresh settings" className="rounded-full hover:bg-slate-200 hover:text-slate-950" disabled={refreshing || saving} onClick={onRequestRefresh} size="icon-sm" variant="ghost">
              <RefreshCw className={cn('size-4', refreshing && 'animate-spin')} />
            </Button>
          </DisabledAction>
          <Button aria-label="Close settings" className="rounded-full bg-slate-200 hover:bg-slate-300 hover:text-slate-950" onClick={onRequestClose} size="icon-sm" variant="ghost">
            <X className="size-4" />
          </Button>
        </div>
        <nav aria-label="Settings categories" className="mt-3 flex flex-wrap gap-1 sm:gap-1.5">
          {topLevelSettingsGroups.map(group => {
            const active = group.id === activeGroupId;
            return (
              <button key={group.id} type="button" aria-current={active ? 'page' : undefined} onClick={() => onSelectGroup(group.id)}
                className={cn('rounded-full px-2 py-2 text-xs font-semibold focus-visible:outline-cyan-800 sm:px-3 sm:text-sm',
                  active ? 'bg-cyan-800 text-white' : 'bg-slate-200/70 text-slate-700 hover:bg-slate-200')}>
                {group.label}<span className="sr-only"> {group.description}</span>
              </button>
            );
          })}
        </nav>
      </header>
      <div key={activeGroupId} aria-label="Settings workspace" role="region" tabIndex={0}
        className="project-scroll min-h-0 flex-1 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-cyan-700"
        data-testid="settings-workspace-scroll-area">
        <h2 className="sr-only">{activeGroupMeta.label}</h2>
        {activePanelContent}
      </div>
      <footer className="flex shrink-0 items-center justify-end gap-2 border-t border-slate-200 bg-white px-4 py-3 sm:px-6 sm:py-4">
        <div className="mr-auto min-w-0">
          <ApplicationStateNotice compact className="border-slate-200 bg-slate-100 text-slate-700 hover:bg-slate-200" />
        </div>
        <ProjectLightControlButton onClick={onRequestClose} type="button">Cancel</ProjectLightControlButton>
        <DisabledAction disabled={!dirty || saving} reason={saving ? 'Autark-OS is already saving these settings.' : 'Make a change before saving settings.'}>
          <ProjectPrimaryButton className="project-primary" disabled={!dirty || saving} onClick={onSave} type="button">
            {saving && <Loader2 className="size-4 animate-spin" />}{saving ? 'Saving' : 'Save changes'}
          </ProjectPrimaryButton>
        </DisabledAction>
      </footer>
    </section>
  );
}

export default SettingsPage;

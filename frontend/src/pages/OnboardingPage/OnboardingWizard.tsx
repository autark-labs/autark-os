import { appDrive } from '@/api/appDrive';
import { useAppDrives } from '@/repositories/systemRepository';
import { useCallback, useEffect, useRef, useState } from 'react';
import { revealSetupDetails, SetupPanel } from './SetupPanel';
import { managedApplications } from '@/repositories/applicationStateRepository.logic';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { ArrowRight, CheckCircle2, ChevronLeft, Loader2 } from 'lucide-react';
import { SystemAPIClient } from '@/api/SystemAPIClient';
import { apiErrorMessage } from '@/api/httpClient';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { PageLoadingState } from '@/components/autark-os/PageLoadingState';
import { ProjectLightControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import type { OnboardingState, SystemSetupStatus } from '@/types/system';
import {
  REVIEW_STEP,
  cleanPrivateAccessChoice,
  draftFromState,
  completedOnboardingSteps,
  validateServer,
  type OnboardingDraft,
  type PrivateAccessChoice,
} from './OnboardingWizard.logic';

type OnboardingWizardProps = {
  onComplete: (connectTailscale: boolean) => void;
};


function OnboardingWizard({ onComplete }: OnboardingWizardProps) {
  const [state, setState] = useState<OnboardingState | null>(null);
  const [setupStatus, setSetupStatus] = useState<SystemSetupStatus | null>(null);
  const [draft, setDraft] = useState<OnboardingDraft>(emptyDraft());
  const drives = useAppDrives(!!state);
  const { refetch: checkDrives } = drives;
  const missingDrive = drives.data?.connected === false;
  const inventory = useApplicationStateRepository();
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [advancedFinish, setAdvancedFinish] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const loadRequestId = useRef(0);

  const load = useCallback(async () => {
    const requestId = ++loadRequestId.current;
    setLoading(true);
    setError(null);
    try {
      const [nextState, nextSetup] = await Promise.all([SystemAPIClient.onboarding(), SystemAPIClient.setupStatus()]);
      if (loadRequestId.current !== requestId) return;
      setState(nextState);
      setSetupStatus(nextSetup);
      setDraft(draftFromState(nextState));

    } catch (loadError) {
      if (loadRequestId.current !== requestId) return;
      setError(apiErrorMessage(loadError, 'Setup could not be loaded.'));
    } finally {
      if (loadRequestId.current === requestId) setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
    return () => {
      loadRequestId.current += 1;
    };
  }, [load]);

  const readiness = state?.doctor.readiness;
  const isReviewStep = (state?.currentStep ?? 0) >= REVIEW_STEP;
  const canFinish = Boolean(readiness?.canCompleteOnboarding && (!readiness.finishAnywayRequiresAdvanced || advancedFinish));
  const existing = [...managedApplications(inventory.applicationState), ...inventory.otherApplications];

  async function reconnectDrive() {
    setSaving(true);
    setError(null);
    try {
      await appDrive.reconnect();
      setState(await SystemAPIClient.onboarding());
      await checkDrives();
    } catch (failure) {
      setError(apiErrorMessage(failure, 'Reconnect your original app drive and try again.'));
    } finally {
      setSaving(false);
    }
  }

  async function move(review: boolean) {
    if (!state || saving) return;
    const validation = review && validateServer(draft);
    if (validation) {
      setError(validation);
      return;
    }
    setSaving(true);
    setError(null);
    setAdvancedFinish(false);
    try {
      const next = await SystemAPIClient.updateOnboarding({
        status: 'in_progress',
        currentStep: review ? REVIEW_STEP : 0,
        ...(review && {
          deviceName: draft.deviceName.trim(),
          backupPosture: 'later',
          privateAccessChoice: draft.privateAccessChoice,
          recommendedApps: [],
          completedSteps: completedOnboardingSteps(state.tailscaleConnected),
        }),
      });
      setState(next);
      setDraft(draftFromState(next));
    } catch (saveError) {
      void checkDrives();
      setError(apiErrorMessage(saveError, 'Autark-OS could not save setup progress.'));
    } finally {
      setSaving(false);
    }
  }

  const finish = useCallback(async () => {
    if (!state || !readiness) return;
    if (!readiness.canCompleteOnboarding) {
      setError(readiness.summary);
      return;
    }
    if (readiness.finishAnywayRequiresAdvanced && !advancedFinish) {
      setError('Review Advanced finish before completing setup with remaining optional work.');
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const completed = await SystemAPIClient.completeOnboarding(advancedFinish);
      onComplete(completed.privateAccessChoice === 'setup-now' && !completed.tailscaleConnected);
    } catch (saveError) {
      // Completion may have committed before its response was lost. This small
      // durable read does not depend on the host checks that may currently fail.
      const progress = await SystemAPIClient.setupProgress().catch(() => null);
      if (progress?.setupComplete) {
        onComplete(state.privateAccessChoice === 'setup-now' && !state.tailscaleConnected);
        return;
      }
      void checkDrives();
      const refreshed = await SystemAPIClient.onboarding().catch(() => null);
      if (refreshed) {
        setState(refreshed);
        setDraft(draftFromState(refreshed));
      }
      setAdvancedFinish(false);
      setError(apiErrorMessage(saveError, 'Setup could not be confirmed. Your choices are retained; check readiness and try again.'));
    } finally {
      setSaving(false);
    }
  }, [advancedFinish, checkDrives, onComplete, readiness, state]);


  const updateDraft = useCallback((updates: Partial<OnboardingDraft>) => {
    setDraft((currentDraft) => ({ ...currentDraft, ...updates }));
  }, []);


  if (loading) return <OnboardingLoadingState />;
  if (!state) return <OnboardingLoadError message={error || 'Setup could not be loaded.'} onRetry={() => void load()} />;

  const resources = setupStatus?.existingInstall?.resources?.filter(resource =>
    !existing.some(app => app.evidence?.resourceId === resource.id));
  const blocked = isReviewStep && !canFinish;

  return (
    <SetupPanel
      step={isReviewStep ? 'Review' : 'Server'}
      title={isReviewStep ? 'Ready to finish?' : 'Name your server'}
      actions={<>
        {isReviewStep && (
          <ProjectLightControlButton className="h-10" disabled={saving} onClick={() => void move(false)} type="button">
            <ChevronLeft className="size-4" /> Back
          </ProjectLightControlButton>
        )}
        {missingDrive ? (
          <ProjectPrimaryButton className="project-primary h-auto min-h-10 flex-1 whitespace-normal" disabled={saving} onClick={() => void reconnectDrive()} type="button">
            Check reconnected drive
          </ProjectPrimaryButton>
        ) : (
          <DisabledAction className="flex-1" disabled={saving || blocked} reason={saving ? 'Autark-OS is saving setup.' : readiness?.summary || 'Review setup before finishing.'}>
            <ProjectPrimaryButton className="project-primary h-10 flex-1" disabled={saving || blocked}
              onClick={() => isReviewStep ? void finish() : void move(true)} type="button">
              {isReviewStep ? (advancedFinish ? 'Finish anyway' : 'Finish setup') : 'Review setup'}
              {saving ? <Loader2 className="size-4 animate-spin" /> : <ArrowRight className="size-4" />}
            </ProjectPrimaryButton>
          </DisabledAction>
        )}
      </>}
    >
      {missingDrive && <p role="alert" className="rounded-xl bg-amber-100 p-3 text-amber-950">Reconnect the original {drives.data?.current} drive to continue setup.</p>}
      {error && <p role="alert" className="rounded-xl bg-red-50 p-3 text-red-800">{error}</p>}
      <fieldset className="grid min-w-0 gap-4" disabled={saving}>
        {isReviewStep ? (
          <>
            <dl className="grid gap-3 rounded-xl bg-sky-100 p-4">
              <SummaryLine label="Server" value={draft.deviceName} />
              <SummaryLine label="Saved folders" value="Docker storage on this server" />
              <SummaryLine label="Access" value={privateAccessSummary(draft.privateAccessChoice, state.tailscaleConnected)} />
              <SummaryLine label="Backups" value="Manual on this server" />
            </dl>
            <p className="text-slate-600">Open Backups to save and restore app settings and data. Running apps stop during backup and restart automatically.</p>
            {readiness?.finishAnywayRequiresAdvanced && readiness.canCompleteOnboarding && (
              <label className="flex items-start gap-3 rounded-xl bg-amber-100 p-4 text-amber-950">
                <Checkbox className="mt-0.5" checked={advancedFinish} onCheckedChange={checked => setAdvancedFinish(checked === true)} />
                <span><strong className="mb-1 block">Finish with optional work remaining</strong>
                  {readiness.summary} You can finish these checks in Access or Diagnostics later.
                </span>
              </label>
            )}
          </>
        ) : (
          <>
            <p className="text-slate-600">Choose a name you’ll recognize on your network.</p>
            <label className="grid gap-2 font-semibold" htmlFor="device-name">
              Device name
              <Input className="h-11 font-normal" id="device-name" onChange={event => updateDraft({ deviceName: event.target.value })} value={draft.deviceName} />
            </label>
            <div className="grid gap-1.5">
              <label className="grid gap-2 font-semibold">
                Access after setup
                <select className="h-11 w-full min-w-0 rounded-lg border px-2 font-normal" value={draft.privateAccessChoice}
                  onChange={event => updateDraft({ privateAccessChoice: cleanPrivateAccessChoice(event.target.value, state.tailscaleConnected) })}>
                  <option value="local-only">Local only for now</option>
                  <option value="setup-now">Set up Tailscale next</option>
                  <option value="already-connected">I already use Tailscale</option>
                </select>
              </label>
              <p className="text-xs leading-5 text-slate-600">
                {state.tailscaleConnected ? 'Tailscale is already connected. Setup leaves that connection in place.'
                  : draft.privateAccessChoice === 'setup-now' ? 'After setup, Access will guide you through connecting this server.'
                  : draft.privateAccessChoice === 'already-connected' ? 'This server isn’t connected yet. You can connect it later in Access.'
                  : 'You can set up private access later in Access.'}
              </p>
            </div>
            <p className="text-sm text-slate-600">Docker stores saved folders on this server. After setup, open Backups to save copies manually or set a schedule.</p>
          </>
        )}
        {(existing.length > 0 || resources?.length || setupStatus?.existingInstall?.conflict) ? (
          <aside className="grid gap-1 rounded-xl bg-amber-100 p-4 text-amber-950">
            <h2 className="font-semibold">Found on this server</h2>
            {existing.map(app => <p key={app.id}>{app.name} · {app.relationshipLabel}</p>)}
            {resources?.map(resource => <p key={resource.id}>{resource.label} · {resource.summary}</p>)}
            <p>Setup leaves existing apps and files in place.</p>
          </aside>
        ) : null}
        {!inventory.freshness.isCurrent && <p role="status" className="text-amber-900">App inventory is being checked or unavailable. Review existing apps in My Apps before installing anything.</p>}
        {!readiness?.canCompleteOnboarding && <p className="rounded-xl bg-amber-100 p-3 text-amber-950">{readiness?.summary || 'Checking whether setup can finish.'}</p>}
        <details onToggle={revealSetupDetails} open={!readiness?.canCompleteOnboarding || undefined}>
          <summary className="cursor-pointer font-semibold">Server checks · {readiness?.headline}</summary>
          <div className="mt-3 grid gap-3">
            {state.doctor.readiness.groups.map(group => (
              <div className="rounded-xl border border-slate-200 bg-white p-3" key={group.id}>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-semibold">{group.label}</span>
                  <span className={group.status === 'ok' ? 'flex items-center gap-1 text-emerald-800' : 'text-amber-900'}>
                    {group.status === 'ok' ? <><CheckCircle2 className="size-4" />Ready</> : 'Needs attention'}
                  </span>
                </div>
                <p className="mt-1 text-slate-600">{group.message}</p>
              </div>
            ))}
            <details onToggle={revealSetupDetails}>
              <summary className="cursor-pointer font-semibold">Technical readiness details</summary>
              <div className="mt-3 grid gap-2 text-slate-600">
                <p>Local setup URL <code>{state.doctor.lanUrl}</code></p>
                {state.doctor.checks.map(check => <p key={check.id}><strong className="block text-slate-900">{check.label}</strong>{check.message}</p>)}
              </div>
            </details>
          </div>
        </details>
        <p className="text-xs text-slate-600">{isReviewStep ? 'Your settings are saved. Add apps in Discover after setup.' : 'Review saves your settings. No apps will be installed.'}</p>
      </fieldset>
    </SetupPanel>
  );
}

function SummaryLine({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex flex-wrap justify-between gap-x-4 gap-y-1">
      <dt className="text-slate-600">{label}</dt>
      <dd className="font-semibold">{value}</dd>
    </div>
  );
}

function OnboardingLoadingState() {
  return <PageLoadingState fullScreen model={{ description: 'Checking your setup progress and appliance readiness.', title: 'Loading setup' }} />;
}

function OnboardingLoadError({ message, onRetry }: { message: string; onRetry: () => void }) {
  return <PageLoadError fullScreen model={{ message, title: 'Setup could not load' }} onRetry={onRetry} />;
}

function emptyDraft(): OnboardingDraft {
  return { deviceName: 'Autark-OS', privateAccessChoice: 'local-only' };
}

function privateAccessSummary(choice: PrivateAccessChoice, connected: boolean) {
  if (connected) return 'Tailscale connected';
  if (choice === 'setup-now') return 'Set up Tailscale next';
  if (choice === 'already-connected') return 'Tailscale is disconnected';
  return 'Local only';
}

export default OnboardingWizard;

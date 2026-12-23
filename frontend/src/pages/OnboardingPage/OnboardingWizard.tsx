import { StarterReview } from '@/components/autark-os/StarterApps';
import { appDrive, type DriveChoice } from '@/api/appDrive';
import { AppDrivePicker, useAppDrives } from '@/components/autark-os/AppDrivePicker';
import { formatStorageBytes } from '@/pages/StoragePage/StoragePage.presentation';
import { useCallback, useEffect, useRef, useState } from 'react';
import { SetupProgress } from './SetupProgress';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import betaScope from '@beta-scope';
import type { ReactNode } from 'react';
import { CheckCircle2, ChevronLeft, ChevronRight, HardDrive, Loader2, ServerCog, ShieldCheck } from 'lucide-react';
import type { LucideIcon } from 'lucide-react';
import { SystemAPIClient } from '@/api/SystemAPIClient';
import { apiErrorMessage } from '@/api/httpClient';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { PageLoadingState } from '@/components/autark-os/PageLoadingState';
import { ProjectDarkControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { MetadataBadge } from '@/components/autark-os/MetadataBadge';
import { StatusBadge } from '@/components/autark-os/StatusBadge';
import { Card, CardContent } from '@/components/ui/card';
import { Checkbox } from '@/components/ui/checkbox';
import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';
import type { OnboardingState, SystemSetupStatus } from '@/types/system';
import {
  REVIEW_STEP,
  draftFromState,
  completedOnboardingSteps,
  validateServer,
  type BackupPosture,
  type OnboardingDraft,
  type PrivateAccessChoice,
} from './OnboardingWizard.logic';

type OnboardingWizardProps = {
  onComplete: (connectTailscale: boolean) => void;
};

const starterApps = betaScope.apps.filter((app) => app.starter);

function OnboardingWizard({ onComplete }: OnboardingWizardProps) {
  const [state, setState] = useState<OnboardingState | null>(null);
  const [setupStatus, setSetupStatus] = useState<SystemSetupStatus | null>(null);
  const [draft, setDraft] = useState<OnboardingDraft>(emptyDraft());
  const [drive, setDrive] = useState<DriveChoice>();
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
  const existing = inventory.applications.filter(app => app.relationship !== 'available');
  const choices = starterApps.filter(app => !existing.some(item => item.id === app.id));
  const selected = choices.filter(app => draft.selectedApps.includes(app.id));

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
      const destination = draft.backupDestination.trim();
      if (review && drive) {
        if (draft.backupPosture === 'external' && state.backupDrives?.some(d => d.path === destination && d.identity === drive.id)) {
          setError('Choose a separate drive for backups.');
          return;
        }
        const saved = await appDrive.setup(drive.id);
        setState({ ...state, backupDrives: state.backupDrives?.filter(d => d.identity !== drive.id), appDrive: saved.current + ' · ' + formatStorageBytes(saved.free) + ' free' });
        setDrive(undefined);
        void drives.refetch();
      }
      const next = await SystemAPIClient.updateOnboarding({
        status: 'in_progress',
        currentStep: review ? REVIEW_STEP : 0,
        ...(review && {
          deviceName: draft.deviceName.trim(),
          backupDestination: draft.backupPosture === 'external' ? destination : undefined,
          backupDriveIdentity: draft.backupPosture === 'external'
            ? state.backupDrives?.find(drive => drive.path === destination)?.identity : undefined,
          backupPosture: draft.backupPosture,
          automaticBackupsEnabled: draft.backupPosture !== 'later' && draft.automaticBackups,
          privateAccessChoice: draft.privateAccessChoice,
          recommendedApps: selected.map(app => app.id),
          completedSteps: completedOnboardingSteps(state.tailscaleConnected),
        }),
      });
      setState(next);
      setDraft(draftFromState(next));
      window.scrollTo(0, 0);
    } catch (saveError) {
      void checkDrives();
      setError(apiErrorMessage(saveError, 'Autark-OS could not save setup progress.'));
    } finally {
      setSaving(false);
    }
  }

  const finish = useCallback(async (start?: () => Promise<void>) => {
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
      await start?.();
      onComplete(completed.privateAccessChoice === 'setup-now' && !completed.tailscaleConnected);
    } catch (saveError) {
      // Completion may have committed before its response was lost. This small
      // durable read does not depend on the host checks that may currently fail.
      const progress = await SystemAPIClient.setupProgress().catch(() => null);
      if (progress?.setupComplete) {
        await start?.();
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

  const FinishButton = selected.length ? ProjectDarkControlButton : ProjectPrimaryButton;

  const updateDraft = useCallback((updates: Partial<OnboardingDraft>) => {
    setDraft((currentDraft) => ({ ...currentDraft, ...updates }));
  }, []);

  const toggleApp = useCallback((appId: string) => {
    setDraft((currentDraft) => ({
      ...currentDraft,
      selectedApps: currentDraft.selectedApps.includes(appId)
        ? currentDraft.selectedApps.filter((id) => id !== appId)
        : [...currentDraft.selectedApps, appId],
    }));
  }, []);

  if (loading) return <OnboardingLoadingState />;
  if (!state) return <OnboardingLoadError message={error || 'Setup could not be loaded.'} onRetry={() => void load()} />;

  return (
    <main className="min-h-screen bg-slate-950 p-4 text-slate-100 md:p-8">
      <section className="mx-auto grid max-w-4xl gap-5">
        <header className="rounded-2xl border border-sky-400/30 bg-slate-900 p-6 shadow-xl shadow-slate-950/30 md:p-8">
          <MetadataBadge tone="info">First boot</MetadataBadge>
          <h1 className="mt-3 text-3xl font-black text-white">Set up Autark-OS</h1>
          <SetupProgress current={isReviewStep ? 'Review' : 'Server'} />
        </header>

        <WizardCard icon={isReviewStep ? ShieldCheck : ServerCog}
          title={isReviewStep ? 'Review your choices' : 'Make it yours'}
          text={isReviewStep ? 'Your settings are saved. Only apps you approve will be installed.' : 'Choose how this server stores your data.'}>
          <fieldset className="grid min-w-0 gap-5" disabled={saving}>
            {(existing.length > 0 || setupStatus?.existingInstall?.resources?.length || setupStatus?.existingInstall?.conflict) ? (
              <aside className="rounded-xl border border-amber-300/30 bg-amber-500/10 p-4 text-sm text-amber-100">
                <h3 className="font-semibold">Found on this server</h3>
                {existing.map(app => <p key={app.id}>{app.name} · {app.relationshipLabel}</p>)}
                {setupStatus?.existingInstall?.resources?.filter(resource => !existing.some(app => app.evidence?.resourceId === resource.id))
                  .map(resource => <p key={resource.id}>{resource.label} · {resource.summary}</p>)}
                <p className="mt-2">Setup leaves existing apps and files in place. Review them in My Apps after setup.</p>
              </aside>
            ) : null}
            {!inventory.freshness.isCurrent && (
              <p role="status" className="text-sm text-amber-100">App inventory is being checked or unavailable. Review existing apps in My Apps before installing anything.</p>
            )}
            {isReviewStep ? (
              <ReviewStep advancedFinish={advancedFinish} draft={draft} onAdvancedFinishChange={setAdvancedFinish}
                readiness={readiness} state={state} starterCount={selected.length} />
            ) : (
              <>
                <DeviceStep deviceName={draft.deviceName} onDeviceNameChange={deviceName => updateDraft({ deviceName })} />
                <div>
                  <h3 className="flex items-center gap-2 font-semibold"><HardDrive className="size-5 text-cyan-300" />Apps and data</h3>
                  <p className="mt-1 break-words text-sm text-slate-300">{drive ? drive.label + ' · ' + formatStorageBytes(drive.free) + ' free' : state.appDrive || state.runtimePath}</p>
                  <p className="my-2 text-sm text-slate-300">Server settings stay on the system drive. Keep your app drive connected.</p>
                  {inventory.applications.some(app => app.relationship === 'managed')
                    ? <p>To move existing apps, finish setup and open Storage.</p>
                    : <AppDrivePicker drives={drives} selected={drive?.id} onSelect={setDrive} setup />}
                </div>
                <BackupsStep state={drive ? { ...state, backupDrives: state.backupDrives?.filter(d => d.identity !== drive.id) } : state} draft={draft} onChange={updateDraft} />
                <details className="rounded-xl border border-sky-400/25 p-4">
                  <summary className="cursor-pointer font-semibold text-cyan-200">Access options</summary>
                  <div className="mt-4 grid gap-4">
                    <AccessStep draft={draft} onChange={updateDraft} state={state} />
                  </div>
                </details>
                {!!choices.length && <div className="grid gap-3">
                  <h3 className="font-semibold">Choose your first apps</h3>
                  <p className="text-sm text-slate-300">Choose any apps or start empty. Nothing installs until you approve it.</p>
                  <div className="grid gap-3 sm:grid-cols-3">
                    {choices.map(app => <ChoiceCard active={draft.selectedApps.includes(app.id)} detail={app.detail} key={app.id} label={app.label} onClick={() => toggleApp(app.id)} />)}
                  </div>
                  {selected.length > 0 && <ProjectDarkControlButton onClick={() => updateDraft({ selectedApps: [] })} type="button">Clear shortlist</ProjectDarkControlButton>}
                </div>}
              </>
            )}
            <details className="text-sm text-slate-300" open={!readiness?.canCompleteOnboarding || undefined}>
              <summary className="cursor-pointer font-semibold">Server checks · {readiness?.headline}</summary>
              <ReadinessStep state={state} />
            </details>
            {isReviewStep && !!selected.length && !missingDrive && <StarterReview revision="initial" ids={selected.map(app => app.id)} disabled={saving || !canFinish} finish={finish} />}
          </fieldset>
        </WizardCard>

        {error && <div className="rounded-xl border border-red-300/25 bg-red-500/10 p-4 text-sm text-red-100" role="alert">{error}</div>}

        <footer className="flex flex-col-reverse gap-3 rounded-2xl border border-sky-400/25 bg-slate-900 p-4 shadow-xl shadow-slate-950/25 sm:flex-row sm:items-center sm:justify-between">
          {isReviewStep ? <ProjectDarkControlButton disabled={saving} onClick={() => void move(false)} type="button">
            <ChevronLeft className="size-4" />
            Back
          </ProjectDarkControlButton> : <p className="text-sm text-slate-300">Review saves your settings. No apps will be installed.</p>}
          {missingDrive ? <div className="grid gap-2">
            <p role="alert">Reconnect the original {drives.data?.current} drive to continue setup.</p>
            <ProjectPrimaryButton disabled={saving} onClick={() => void reconnectDrive()} type="button">Check reconnected drive</ProjectPrimaryButton>
          </div> : isReviewStep ? (
            <DisabledAction disabled={saving || !canFinish} reason={saving ? 'Autark-OS is already saving setup.' : readiness?.summary || 'Review setup before finishing.'}>
              <FinishButton disabled={saving || !canFinish} onClick={() => void finish()} type="button">
                {saving ? <Loader2 className="size-4 animate-spin" /> : <CheckCircle2 className="size-4" />}
                {selected.length ? 'Save for later' : advancedFinish ? 'Finish anyway' : 'Finish setup'}
              </FinishButton>
            </DisabledAction>
          ) : (
            <ProjectPrimaryButton disabled={saving} onClick={() => void move(true)} type="button">
              {saving ? <Loader2 className="size-4 animate-spin" /> : <ChevronRight className="size-4" />}
              Review setup
            </ProjectPrimaryButton>
          )}
        </footer>
      </section>
    </main>
  );
}

function DeviceStep({ deviceName, onDeviceNameChange }: { deviceName: string; onDeviceNameChange: (value: string) => void }) {
  return (
    <div className="grid gap-4">
      <label className="grid max-w-md gap-2 text-sm font-semibold text-white" htmlFor="device-name">
        Device name
        <Input className="border-sky-400/25 bg-slate-800 text-white" id="device-name" onChange={(event) => onDeviceNameChange(event.target.value)} value={deviceName} />
      </label>
      <p className="text-sm leading-6 text-slate-400">This name appears in Autark-OS and helps identify this device on your network.</p>
    </div>
  );
}

function ReadinessStep({ state }: { state: OnboardingState }) {
  const readiness = state.doctor.readiness;
  return (
    <div className="mt-3 grid gap-4">
      <div className="grid gap-3 md:grid-cols-2">
        {readiness.groups.map((group) => (
          <div className="rounded-xl border border-sky-400/25 bg-slate-800 p-4" key={group.id}>
            <div className="flex items-center justify-between gap-3"><span className="font-semibold text-white">{group.label}</span><StatusBadge tone={group.status === 'ok' ? 'success' : 'warning'}>{group.status === 'ok' ? 'Ready' : 'Needs attention'}</StatusBadge></div>
            <p className="mt-2 text-sm leading-6 text-slate-400">{group.message}</p>
          </div>
        ))}
      </div>
      <details className="rounded-xl border border-sky-400/25 bg-slate-800 p-4 text-sm text-slate-300">
        <summary className="cursor-pointer font-semibold text-white">Technical readiness details</summary>
        <div className="mt-3 grid gap-2">{state.doctor.checks.map((check) => <p key={check.id}><span className="font-semibold text-white">{check.label}:</span> {check.message}</p>)}</div>
      </details>
    </div>
  );
}

function AccessStep({ draft, onChange, state }: { draft: OnboardingDraft; onChange: (updates: Partial<OnboardingDraft>) => void; state: OnboardingState }) {
  const accessGroup = state.doctor.readiness.groups.find((group) => group.id === 'private-access');
  return (
    <div className="grid gap-4">
      <div className="grid gap-3 md:grid-cols-3">
        <ChoiceCard active={draft.privateAccessChoice === 'setup-now'} detail="After setup, Access will help you install Tailscale and sign in on this server." label="Set up private access now" onClick={() => onChange({ privateAccessChoice: 'setup-now' })} />
        <ChoiceCard active={draft.privateAccessChoice === 'local-only'} detail="Keep apps on this home network and revisit private access later." label="Use local-only for now" onClick={() => onChange({ privateAccessChoice: 'local-only' })} />
        <ChoiceCard active={draft.privateAccessChoice === 'already-connected'} detail="Use this when Tailscale is already managed outside Autark-OS." label="I already use Tailscale" onClick={() => onChange({ privateAccessChoice: 'already-connected' })} />
      </div>
      <div className="rounded-xl border border-sky-400/25 bg-slate-800 p-4 text-sm leading-6 text-slate-300">
        <p>Local setup URL: <span className="font-semibold text-white">{state.doctor.lanUrl}</span></p>
        {draft.privateAccessChoice === 'setup-now' && <p className="mt-2">{accessGroup?.message || 'Private access is optional.'} After setup, Autark-OS will open this host’s connection guide.</p>}
        {draft.privateAccessChoice === 'local-only' && <p className="mt-2">Local-only setup is supported. You can configure private access from Access later.</p>}
        {draft.privateAccessChoice === 'already-connected' && <p className="mt-2">{state.tailscaleConnected ? 'Autark-OS sees Tailscale connected.' : 'Autark-OS does not see Tailscale connected yet; local access remains available.'}</p>}
      </div>
    </div>
  );
}

function BackupsStep({ state, draft, onChange }: { state: OnboardingState; draft: OnboardingDraft; onChange: (updates: Partial<OnboardingDraft>) => void }) {
  const { backupFrequency, backupDrives = [] } = state;
  return (
    <div className="grid gap-3">
      <h3 className="font-semibold">Routine backups</h3>
      <div className="grid gap-3 md:grid-cols-3">
        <ChoiceCard active={draft.backupPosture === 'routine'} detail="Keep restore points on this device for routine recovery." label="Same-device backups" onClick={() => onChange({ automaticBackups: true, backupPosture: 'routine' })} />
        <ChoiceCard active={draft.backupPosture === 'external'} detail="Use a mounted external drive or off-device folder." label="External backup location" onClick={() => onChange({ automaticBackups: true, backupPosture: 'external' })} />
        <ChoiceCard active={draft.backupPosture === 'later'} detail="Skip routine backups for now; manual backups remain available." label="Configure backups later" onClick={() => onChange({ automaticBackups: false, backupPosture: 'later' })} />
      </div>
      {draft.backupPosture === 'external' && <>
        {backupDrives.map(drive => <ChoiceCard key={drive.path} label={drive.label}
          detail={Math.floor(drive.usableBytes / 1e9) + ' GB free · ' + drive.path}
          active={drive.path === draft.backupDestination} onClick={() => onChange({ backupDestination: drive.path })} />)}
        {!backupDrives.length && <p className="text-sm text-slate-300">No eligible mounted drives found. Connect a backup drive before setup or choose Configure backups later.</p>}
        <details open={draft.backupDestination && !backupDrives.some(d => d.path === draft.backupDestination) ? true : undefined}>
          <summary className="cursor-pointer text-sm text-cyan-200">Advanced · Enter a mounted folder</summary>
          <label className="mt-3 grid gap-2 text-sm font-semibold text-white">Backup destination
            <Input className="border-sky-400/25 bg-slate-800" onChange={event => onChange({ backupDestination: event.target.value })} value={draft.backupDestination} />
          </label>
        </details>
      </>}
      {draft.backupPosture !== 'later' && <label className="flex items-center gap-3 rounded-xl border border-sky-400/25 bg-slate-800 p-4"><Checkbox checked={draft.automaticBackups} onCheckedChange={(checked) => onChange({ automaticBackups: Boolean(checked) })} /><span><span className="block font-semibold text-white">Run routine backups</span><span className="text-sm text-slate-400">{draft.backupPosture === 'external' ? draft.backupDestination || 'Choose a destination above.' : 'Save restore points on the system drive.'}</span></span></label>}
      {draft.backupPosture !== 'later' && <p className="text-sm leading-6 text-slate-400">
        {draft.automaticBackups && <>Backups run {backupFrequency || 'as scheduled'} and pause participating apps while copying data. </>}
        {draft.backupPosture === 'external'
          ? 'Backups pause if this drive disconnects.'
          : 'Same-device backups cannot protect against drive failure.'}
      </p>}
    </div>
  );
}

function ReviewStep({ advancedFinish, draft, onAdvancedFinishChange, readiness, state, starterCount }: { starterCount: number; advancedFinish: boolean; draft: OnboardingDraft; onAdvancedFinishChange: (value: boolean) => void; readiness: OnboardingState['doctor']['readiness'] | undefined; state: OnboardingState }) {
  return (
    <div className="grid gap-4">
      <div className="grid gap-3 rounded-xl border border-sky-400/25 bg-slate-800 p-4 text-sm">
        <SummaryLine label="Server" value={draft.deviceName} />
        <SummaryLine label="Apps and data" value={state.appDrive || state.runtimePath} />
        <SummaryLine label="Access" value={privateAccessSummary(draft.privateAccessChoice, state.tailscaleConnected)} />
        <SummaryLine label="Backups" value={backupSummary(draft.backupPosture, draft.automaticBackups)} />
        {draft.backupPosture === 'external' && <SummaryLine label="Folder" value={draft.backupDestination} />}
        <SummaryLine label="Starter apps" value={starterCount ? starterCount + ' selected' : 'No starter apps'} />
      </div>
      <p className="text-sm text-slate-300">Choosing a backup schedule does not create a backup. Check Backups for verified restore points.</p>
      {readiness?.finishAnywayRequiresAdvanced && readiness.canCompleteOnboarding && <label className="flex gap-3 rounded-xl border border-amber-300/25 bg-amber-500/10 p-4 text-sm text-amber-100"><Checkbox checked={advancedFinish} onCheckedChange={(checked) => onAdvancedFinishChange(Boolean(checked))} /><span><span className="block font-semibold">Finish with optional work remaining</span><span className="mt-1 block leading-6">You can return to Access or Diagnostics after setup to finish the remaining optional checks.</span></span></label>}
      {!readiness?.canCompleteOnboarding && <div className="rounded-xl border border-amber-300/25 bg-amber-500/10 p-4 text-sm text-amber-100">{readiness?.summary || 'Autark-OS is still checking whether setup can finish.'}</div>}
    </div>
  );
}

function ChoiceCard({ active, detail, label, onClick }: { active: boolean; detail: string; label: string; onClick: () => void }) {
  return <button aria-pressed={active} className={cn('min-w-0 break-words rounded-xl border p-3 text-left transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-300 focus-visible:ring-offset-2 focus-visible:ring-offset-slate-950', active ? 'border-cyan-300/50 bg-cyan-400/10' : 'border-sky-400/25 bg-slate-800 hover:bg-slate-700')} onClick={onClick} type="button"><span className="font-semibold text-white">{label}</span><span className="mt-1 block text-sm leading-5 text-slate-300">{detail}</span></button>;
}

function WizardCard({ children, icon: Icon, text, title }: { children: ReactNode; icon: LucideIcon; text: string; title: string }) {
  return (
    <Card className="border-sky-400/30 bg-slate-900 py-0 text-slate-100 shadow-xl shadow-slate-950/30">
      <CardContent className="p-5 md:p-6">
        <div className="mb-5 flex gap-3">
          <span className="grid size-10 shrink-0 place-items-center rounded-xl border border-cyan-300/30 bg-cyan-400/10 text-cyan-100"><Icon className="size-5" /></span>
          <div><h2 className="text-xl font-bold text-white">{title}</h2><p className="mt-1 text-sm leading-6 text-slate-400">{text}</p></div>
        </div>
        {children}
      </CardContent>
    </Card>
  );
}

function SummaryLine({ label, value }: { label: string; value: string }) {
  return <div className="flex justify-between gap-3 border-b border-sky-400/20 pb-2 last:border-0 last:pb-0"><span className="text-slate-400">{label}</span><span className="min-w-0 break-all text-right font-semibold text-white">{value}</span></div>;
}

function OnboardingLoadingState() {
  return <PageLoadingState fullScreen model={{ description: 'Checking your setup progress and appliance readiness.', title: 'Loading setup' }} />;
}

function OnboardingLoadError({ message, onRetry }: { message: string; onRetry: () => void }) {
  return <PageLoadError fullScreen model={{ message, title: 'Setup could not load' }} onRetry={onRetry} />;
}

function emptyDraft(): OnboardingDraft {
  return { automaticBackups: true, backupDestination: '', backupPosture: 'routine', deviceName: 'Autark-OS', privateAccessChoice: 'local-only', selectedApps: [] };
}

function privateAccessSummary(choice: PrivateAccessChoice, connected: boolean) {
  if (connected) return 'Connected';
  if (choice === 'setup-now') return 'Set up now';
  if (choice === 'already-connected') return 'Reconnect';
  return 'Local only';
}

function backupSummary(posture: BackupPosture, automaticBackups: boolean) {
  if (posture === 'later') return 'Later';
  if (!automaticBackups) return posture === 'external' ? 'External folder · manual only' : 'Same device · manual only';
  if (posture === 'external') return 'External folder';
  return 'Same device';
}

export default OnboardingWizard;

import { useEffect, useRef, useState, type FormEvent } from 'react';
import betaScope from '@beta-scope';
import { ArrowRight, Boxes, Copy, Download, LoaderCircle, RefreshCw, ShieldCheck, Trash2, Unplug } from 'lucide-react';
import { apiErrorMessage } from '@/api/httpClient';
import type { ProStatusResponse } from '@/api/pro';
import type { ProProductState } from '@/api/proProductState';
import { Button } from '@/components/ui/button';
import { ContextChip } from '@/components/autark-os/ContextChip';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { PageNotice } from '@/components/autark-os/PageNotice';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectDarkControlButton, ProjectPrimaryButton, ProjectWarningButton } from '@/components/primitives/ProjectButtons';
import { ProjectPanel } from '@/components/primitives/Surface';
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Input } from '@/components/ui/input';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { ExtensionSlot } from '@/extensions/ExtensionSlot';
import { showActionErrorNotification, showActionNotification } from '@/lib/actionNotifications';
import { copyText } from '@/lib/copyText';
import { terminalJob, useAutarkOsJobQuery } from '@/repositories/jobRepository';
import {
  useActivateProMutation,
  useCheckProModuleReleaseMutation,
  useContinueProActivationMutation,
  useDeactivateProMutation,
  useInstallOrUpdateProModuleMutation,
  useProProductStateRepository,
  useProStatusRepository,
  useRefreshProEntitlementMutation,
  useRemoveProModuleMutation,
} from '@/repositories/proRepository';
import { proLifecycleModel } from './proLifecycleModel';

const moduleRemovalConfirmation = 'REMOVE-AUTARK-PRO';
const deactivationConfirmation = 'DEACTIVATE-AUTARK-PRO';

function ProPage() {
  const statusQuery = useProStatusRepository();
  const productQuery = useProProductStateRepository();
  const activate = useActivateProMutation();
  const continueActivation = useContinueProActivationMutation();
  const refresh = useRefreshProEntitlementMutation();
  const checkRelease = useCheckProModuleReleaseMutation();
  const install = useInstallOrUpdateProModuleMutation();
  const remove = useRemoveProModuleMutation();
  const deactivate = useDeactivateProMutation();
  const status = statusQuery.data ?? null;
  const moduleJob = useAutarkOsJobQuery(status?.module?.jobId ?? null);
  const guidanceRef = useRef<HTMLElement>(null);
  const completedModuleJobId = moduleJob.data && terminalJob(moduleJob.data) ? moduleJob.data.jobId : null;
  const { refetch: refetchStatus } = statusQuery;
  const { refetch: refetchProduct } = productQuery;
  const [activationCode, setActivationCode] = useState('');
  const [activationError, setActivationError] = useState<string | null>(null);
  const [removalOpen, setRemovalOpen] = useState(false);
  const [removalConfirmation, setRemovalConfirmation] = useState('');
  const [deactivationOpen, setDeactivationOpen] = useState(false);
  const [deactivationPhrase, setDeactivationPhrase] = useState('');
  const [moduleRetentionAcknowledged, setModuleRetentionAcknowledged] = useState(false);
  const [accountRetentionAcknowledged, setAccountRetentionAcknowledged] = useState(false);
  const busy = activate.isPending
    || continueActivation.isPending
    || refresh.isPending
    || checkRelease.isPending
    || install.isPending
    || remove.isPending
    || deactivate.isPending
    || Boolean(moduleJob.data && !terminalJob(moduleJob.data));

  useEffect(() => {
    document.title = 'Autark Pro · Autark-OS';
  }, []);

  useEffect(() => {
    if (completedModuleJobId) {
      void refetchStatus();
      void refetchProduct();
    }
  }, [completedModuleJobId, refetchProduct, refetchStatus]);

  function reviewGuidance() {
    guidanceRef.current?.focus({ preventScroll: true });
    guidanceRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  function submitActivation(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const code = activationCode.trim();
    if (code.length < 8) {
      setActivationError('Enter the complete one-time activation code.');
      return;
    }
    setActivationError(null);
    activate.mutate(code, {
      onError: (error) => handleError(error, 'Autark Pro activation failed'),
      onSuccess: () => {
        setActivationCode('');
        notify('Autark Pro activated', 'This server verified its signed entitlement.');
      },
    });
  }

  function resumeActivation() {
    const activationId = status?.activation.activationId;
    if (!activationId) return;
    continueActivation.mutate(activationId, {
      onError: (error) => handleError(error, 'Autark Pro activation failed'),
      onSuccess: () => notify('Autark Pro activated', 'This server verified its signed entitlement.'),
    });
  }

  function refreshLicense() {
    refresh.mutate(undefined, {
      onError: (error) => handleError(error, 'Pro license check failed'),
      onSuccess: () => notify('Pro license checked', 'The last verified entitlement is available locally.'),
    });
  }

  function installExtension() {
    install.mutate(undefined, {
      onError: (error) => handleError(error, 'Pro installation failed'),
      onSuccess: (job) => showActionNotification(job),
    });
  }

  function checkForExtensionRelease() {
    checkRelease.mutate(undefined, {
      onError: (error) => handleError(error, 'Pro release check failed'),
      onSuccess: (job) => showActionNotification(job),
    });
  }

  function removeExtension() {
    remove.mutate(removalConfirmation, {
      onError: (error) => handleError(error, 'Private extension removal failed'),
      onSuccess: (job) => {
        closeRemoval();
        showActionNotification(job);
      },
    });
  }

  function deactivatePro() {
    deactivate.mutate({
      acknowledgeAccountAssociationRetained: accountRetentionAcknowledged,
      acknowledgeModuleDataRetained: moduleRetentionAcknowledged,
      confirmation: deactivationPhrase,
    }, {
      onError: (error) => handleError(error, 'Autark Pro deactivation failed'),
      onSuccess: (result) => {
        closeDeactivation();
        notify('Autark Pro deactivated', result.message);
      },
    });
  }

  function closeRemoval() {
    setRemovalOpen(false);
    setRemovalConfirmation('');
  }

  function closeDeactivation() {
    setDeactivationOpen(false);
    setDeactivationPhrase('');
    setModuleRetentionAcknowledged(false);
    setAccountRetentionAcknowledged(false);
  }

  function handleError(error: unknown, title: string) {
    showActionErrorNotification(error, title);
  }

  if ((statusQuery.isLoading && !status) || (productQuery.isLoading && !productQuery.data)) return <LoadingState />;
  if (!status) return <UnavailableState message={apiErrorMessage(statusQuery.error, 'The local extension service did not return a status.')} onRetry={() => void statusQuery.refetch()} />;
  if (!productQuery.data) return <UnavailableState message={apiErrorMessage(productQuery.error, 'The canonical Pro state could not be loaded.')} onRetry={() => void productQuery.refetch()} />;

  const refreshError = statusQuery.error || productQuery.error || moduleJob.error;
  const product = productQuery.data;
  const lifecycle = proLifecycleModel(status, product);
  const primaryAction = betaScope.proInstallationAvailable || lifecycle.primaryAction === 'review-guidance'
    ? lifecycle.primaryAction : null;
  const extensionActive = lifecycle.guidanceAvailable;
  const canConfirmRemoval = removalConfirmation === moduleRemovalConfirmation && !busy;
  const canConfirmDeactivation = deactivationPhrase === deactivationConfirmation
    && moduleRetentionAcknowledged
    && accountRetentionAcknowledged
    && !busy;

  const statusSummary = (
    <dl className="mt-5 grid gap-3 text-sm sm:grid-cols-2 xl:grid-cols-4" aria-label="Autark Pro lifecycle status">
      <LifecycleValue label="License" value={formatLifecycleToken(product.softwareEntitlement.state)} />
      <LifecycleValue label="Software updates" value={updateStatus(product)} />
      <LifecycleValue label="Online access check" value={hostedStatus(product)} />
      <LifecycleValue label="Private extension" value={moduleStatus(product, extensionActive)} />
    </dl>
  );
  const details = (
    <LifecycleDetails onCopy={(value, label) => void copyLifecycleValue(value, label)} product={product} status={status} />
  );

  if (!betaScope.proInstallationAvailable && !refreshError && !busy
    && product.softwareEntitlement.state === 'absent' && product.agent.state === 'not_installed'
    && status.entitlement.state === 'NOT_ACTIVATED' && !status.device.registered && status.activation.state === 'idle'
    && status.module.state === 'NOT_INSTALLED' && !status.module.jobId) {
    return (
      <PageShell className="bg-transparent">
        <ExtensionActionTarget actionId="review-pro" routeId="pro">
          <PageNotice icon={Boxes} title="Autark Pro is paused"
            message="New activations are paused during the Community Edition beta. Your server and installed apps are available as usual.">
            <BetaAvailability />
            {statusSummary}
            {details}
          </PageNotice>
        </ExtensionActionTarget>
      </PageShell>
    );
  }

  return (
    <PageShell>
      {!betaScope.proInstallationAvailable && <BetaAvailability />}
      <ExtensionActionTarget actionId="review-pro" routeId="pro">
        <ProjectPanel className="overflow-hidden p-0">
          <div className="bg-app-hero-default p-6 md:p-8">
            <div className="flex flex-wrap items-start justify-between gap-5">
              <div className="max-w-3xl">
                <p className="text-xs font-bold uppercase tracking-[0.16em] text-cyan-200/80">Signed private extension</p>
                <h1 className="mt-3 text-3xl font-black tracking-tight text-white md:text-5xl">{!betaScope.proInstallationAvailable && lifecycle.primaryAction === 'activate' ? 'Autark Pro is deferred' : lifecycle.title}</h1>
                <p className="mt-4 max-w-2xl text-sm leading-6 text-sky-100/75 sm:text-base">{!betaScope.proInstallationAvailable && (lifecycle.primaryAction === 'activate' || lifecycle.primaryAction === 'continue-activation') ? 'Core remains available independently of Pro. Existing license details are retained; new activation and installation are outside this beta.' : lifecycle.description}</p>
                {statusSummary}
                <div className="mt-6 flex flex-wrap gap-3">
                  {primaryAction === 'review-guidance' && <ProjectPrimaryButton onClick={reviewGuidance} type="button"><ArrowRight className="size-4" />Review guidance</ProjectPrimaryButton>}
                  {primaryAction === 'continue-activation' && <ProjectPrimaryButton disabled={busy} onClick={resumeActivation} type="button"><ArrowRight className="size-4" />Continue activation</ProjectPrimaryButton>}
                  {primaryAction === 'check-release' && <ProjectPrimaryButton disabled={busy} onClick={checkForExtensionRelease} type="button">{busy ? <LoaderCircle className="size-4 animate-spin" /> : <RefreshCw className="size-4" />}Check for update</ProjectPrimaryButton>}
                  {primaryAction === 'install-release' && <ProjectPrimaryButton disabled={busy} onClick={installExtension} type="button">{busy ? <LoaderCircle className="size-4 animate-spin" /> : <Download className="size-4" />}{status.module.activeDigest ? 'Update private extension' : 'Install private extension'}</ProjectPrimaryButton>}
                  {lifecycle.canRefreshEntitlement && <ProjectDarkControlButton disabled={busy} onClick={refreshLicense} type="button"><RefreshCw className={`size-4 ${refresh.isPending ? 'animate-spin' : ''}`} />Check license</ProjectDarkControlButton>}
                  {lifecycle.canRemoveModule && <ProjectWarningButton disabled={busy} onClick={() => setRemovalOpen(true)} type="button"><Trash2 className="size-4" />Remove private extension</ProjectWarningButton>}
                  {lifecycle.canDeactivate && <ProjectDarkControlButton disabled={busy} onClick={() => setDeactivationOpen(true)} type="button"><Unplug className="size-4" />Deactivate Pro</ProjectDarkControlButton>}
                </div>
              </div>
              <ContextChip label={refreshError ? 'Pro refresh paused' : moduleJob.data && !terminalJob(moduleJob.data) ? 'Pro operation in progress' : lifecycle.reason ? 'Pro needs review' : 'Pro status'} title="Pro / Current status" tone={refreshError || lifecycle.reason ? 'warning' : 'muted'}>
                {refreshError ? <><p>Pro status could not refresh. Previous information remains visible; an operation may still be running.</p><Button disabled={statusQuery.isFetching || productQuery.isFetching || moduleJob.isFetching} onClick={() => void Promise.all([statusQuery.refetch(), productQuery.refetch(), ...(status.module.jobId ? [moduleJob.refetch()] : [])])} size="sm" type="button">Check Pro status</Button></> : <p>{lifecycle.reason || lifecycle.description}</p>}
                {moduleJob.data && <JobProgress job={moduleJob.data} subjectLabel="Private extension" />}
              </ContextChip>
              <span className="grid size-14 place-items-center rounded-2xl border border-cyan-300/20 bg-cyan-400/10 text-cyan-100"><ShieldCheck className="size-7" /></span>
            </div>
          </div>
        </ProjectPanel>
      </ExtensionActionTarget>

      {primaryAction === 'activate' && (
        <ProjectPanel>
          <h2 className="text-lg font-semibold text-white">Activate this server</h2>
          <p className="mt-1 text-sm leading-6 text-slate-400">The one-time code is sent directly to the control plane and is not stored in the browser.</p>
          <form className="mt-5 grid gap-3 sm:grid-cols-[minmax(0,1fr)_auto] sm:items-end" onSubmit={submitActivation}>
            <label className="grid gap-1.5 text-sm font-medium text-white" htmlFor="pro-activation-code">Device activation code<Input autoCapitalize="characters" autoComplete="off" disabled={busy} id="pro-activation-code" aria-describedby="pro-activation-error" aria-invalid={Boolean(activationError)} maxLength={128} onChange={(event) => { setActivationCode(event.target.value); setActivationError(null); }} placeholder="AUTARK-PRO-XXXX-XXXX" spellCheck={false} value={activationCode} /><span className="min-h-5 text-xs text-destructive" id="pro-activation-error">{activationError}</span></label>
            <ProjectPrimaryButton disabled={busy || activationCode.trim().length < 8} type="submit">{busy ? <LoaderCircle className="size-4 animate-spin" /> : <ArrowRight className="size-4" />}Verify this server</ProjectPrimaryButton>
          </form>
        </ProjectPanel>
      )}


      {details}

      {extensionActive && <section aria-label="Autark Pro guidance" ref={guidanceRef} tabIndex={-1}><ExtensionSlot extensionId="autark-pro" required showErrors surface="pro.dashboard" /></section>}

      <RemovalDialog busy={busy} confirmation={removalConfirmation} onConfirm={removeExtension} onConfirmationChange={setRemovalConfirmation} onOpenChange={(open) => open ? setRemovalOpen(true) : closeRemoval()} open={removalOpen} ready={canConfirmRemoval} />
      <DeactivationDialog accountAcknowledged={accountRetentionAcknowledged} busy={busy} moduleAcknowledged={moduleRetentionAcknowledged} onAccountAcknowledged={setAccountRetentionAcknowledged} onConfirm={deactivatePro} onModuleAcknowledged={setModuleRetentionAcknowledged} onOpenChange={(open) => open ? setDeactivationOpen(true) : closeDeactivation()} onPhraseChange={setDeactivationPhrase} open={deactivationOpen} phrase={deactivationPhrase} ready={canConfirmDeactivation} />
    </PageShell>
  );
}

function BetaAvailability() {
  return (
    <p className="text-sm leading-6 text-slate-300">
      New Pro activation and extension installation are deferred during the Core beta. Existing status, license checks and removal remain available.
      Phone pairing, hosted monitoring and push alerts are not available in this beta. For licensing help, contact{' '}
      <a className="underline underline-offset-4" href="mailto:licensing@autarklabs.com">licensing@autarklabs.com</a>.
    </p>
  );
}

function LifecycleDetails({ onCopy, product, status }: { onCopy: (value: string, label: string) => void; product: ProProductState; status: ProStatusResponse }) {
  return (
    <ProjectPanel>
      <div className="flex flex-wrap items-start justify-between gap-3"><div><h2 className="text-lg font-semibold text-white">Lifecycle details</h2><p className="mt-1 text-sm text-slate-400">License and extension information stored on this server.</p></div><span className="rounded-full border border-sky-300/20 px-2.5 py-1 text-xs font-semibold text-sky-100">{formatLifecycleToken(product.agent.health)}</span></div>
      <dl className="mt-5 grid gap-3 text-sm sm:grid-cols-2 xl:grid-cols-3">
        <LifecycleValue label="Plan" value={formatPlan(status.entitlement.plan)} />
        <CopyableLifecycleValue label="Installation identity" onCopy={onCopy} value={status.device.publicKeyFingerprint} />
        <LifecycleValue label="Last license verification" value={formatLifecycleDate(status.refresh.lastSuccessAt ?? status.entitlement.lastVerifiedServerTime)} />
        <LifecycleValue label="Last release check or change" value={formatLifecycleDate(status.module.lastTransitionAt)} />
        <LifecycleValue label="Last successful transition" value={formatLifecycleDate(status.module.lastSuccessfulTransitionAt)} />
        <LifecycleValue label="Update eligibility" value={updateStatus(product)} />
        <CopyableLifecycleValue label="Active extension" onCopy={onCopy} value={extensionValue(product.agent.componentVersion, product.agent.digestPrefix)} />
        <CopyableLifecycleValue label="Previous extension" onCopy={onCopy} value={extensionValue(status.module.previousComponentVersion, status.module.previousDigest)} />
        <LifecycleValue label="Available signed release" value={status.module.candidateVersion ?? 'None checked'} />
      </dl>
    </ProjectPanel>
  );
}

function LifecycleValue({ label, value }: { label: string; value: string }) {
  return <div className="rounded-xl border border-cyan-200/15 bg-slate-950/20 px-3 py-2"><dt className="text-[11px] font-bold uppercase tracking-[0.12em] text-cyan-100/60">{label}</dt><dd className="mt-1 break-words font-semibold text-white">{value}</dd></div>;
}

function CopyableLifecycleValue({ label, onCopy, value }: { label: string; onCopy: (value: string, label: string) => void; value: string }) {
  const copyable = value !== 'Not available' && value !== 'None checked';
  return <div className="rounded-xl border border-cyan-200/15 bg-slate-950/20 px-3 py-2"><dt className="text-[11px] font-bold uppercase tracking-[0.12em] text-cyan-100/60">{label}</dt><dd className="mt-1 flex items-center gap-2 font-semibold text-white"><span className="min-w-0 break-all">{abbreviate(value)}</span>{copyable && <button aria-label={`Copy ${label}`} className="shrink-0 rounded-md p-1 text-cyan-100 hover:bg-cyan-400/10 focus-visible:outline focus-visible:outline-2 focus-visible:outline-cyan-200" onClick={() => onCopy(value, label)} type="button"><Copy className="size-3.5" /></button>}</dd></div>;
}

function RemovalDialog({ busy, confirmation, onConfirm, onConfirmationChange, onOpenChange, open, ready }: { busy: boolean; confirmation: string; onConfirm: () => void; onConfirmationChange: (value: string) => void; onOpenChange: (open: boolean) => void; open: boolean; ready: boolean }) {
  return <AlertDialog onOpenChange={onOpenChange} open={open}><AlertDialogContent className="border-orange-400/30 bg-slate-950 text-slate-100"><AlertDialogHeader><AlertDialogTitle>Remove the private extension?</AlertDialogTitle><AlertDialogDescription className="text-slate-400">Autark-OS will stop and remove the signed private extension. Community keeps your apps, accounts, settings, backups and local extension data. Open apps in My Apps and follow running jobs in Activity. Removing the extension does not deactivate your license.</AlertDialogDescription></AlertDialogHeader><label className="grid gap-2 text-sm font-medium text-slate-100" htmlFor="pro-remove-confirmation">Type {moduleRemovalConfirmation} to confirm<Input autoComplete="off" id="pro-remove-confirmation" onChange={(event) => onConfirmationChange(event.target.value)} value={confirmation} /></label><AlertDialogFooter><ProjectDarkControlButton disabled={busy} onClick={() => onOpenChange(false)} type="button">Keep extension</ProjectDarkControlButton><ProjectWarningButton disabled={!ready} onClick={onConfirm} type="button">{busy ? <LoaderCircle className="size-4 animate-spin" /> : <Trash2 className="size-4" />}Remove extension</ProjectWarningButton></AlertDialogFooter></AlertDialogContent></AlertDialog>;
}

function DeactivationDialog({ accountAcknowledged, busy, moduleAcknowledged, onAccountAcknowledged, onConfirm, onModuleAcknowledged, onOpenChange, onPhraseChange, open, phrase, ready }: { accountAcknowledged: boolean; busy: boolean; moduleAcknowledged: boolean; onAccountAcknowledged: (value: boolean) => void; onConfirm: () => void; onModuleAcknowledged: (value: boolean) => void; onOpenChange: (open: boolean) => void; onPhraseChange: (value: string) => void; open: boolean; phrase: string; ready: boolean }) {
  return <AlertDialog onOpenChange={onOpenChange} open={open}><AlertDialogContent className="border-orange-400/30 bg-slate-950 text-slate-100"><AlertDialogHeader><AlertDialogTitle>Deactivate Autark Pro on this appliance?</AlertDialogTitle><AlertDialogDescription className="text-slate-400">Hosted access stops. Community keeps your apps, accounts and backups. Open apps in My Apps and follow running jobs in Activity. Local extension data, device identity and account association are retained.</AlertDialogDescription></AlertDialogHeader><div className="grid gap-3 text-sm text-slate-200"><label className="flex items-start gap-2"><input checked={moduleAcknowledged} className="mt-1" onChange={(event) => onModuleAcknowledged(event.target.checked)} type="checkbox" /><span>I understand that local private-extension data is retained, not deleted.</span></label><label className="flex items-start gap-2"><input checked={accountAcknowledged} className="mt-1" onChange={(event) => onAccountAcknowledged(event.target.checked)} type="checkbox" /><span>I understand that the device identity and account association are retained for recovery and audit.</span></label><label className="grid gap-2 font-medium text-slate-100" htmlFor="pro-deactivate-confirmation">Type {deactivationConfirmation} to confirm<Input autoComplete="off" id="pro-deactivate-confirmation" onChange={(event) => onPhraseChange(event.target.value)} value={phrase} /></label></div><AlertDialogFooter><ProjectDarkControlButton disabled={busy} onClick={() => onOpenChange(false)} type="button">Keep Pro active</ProjectDarkControlButton><ProjectWarningButton disabled={!ready} onClick={onConfirm} type="button">{busy ? <LoaderCircle className="size-4 animate-spin" /> : <Unplug className="size-4" />}Deactivate Pro</ProjectWarningButton></AlertDialogFooter></AlertDialogContent></AlertDialog>;
}

function updateStatus(product: ProProductState) {
  if (product.softwareEntitlement.updatesAllowed) return `Eligible through ${formatLifecycleDate(product.softwareEntitlement.updatesThrough)}`;
  return product.softwareEntitlement.localUseAllowed ? 'No new private-extension releases' : 'Not available';
}

function hostedStatus(product: ProProductState) {
  if (product.hostedServices.allowed) return product.hostedServices.lastVerifiedAt
    ? `Last verified ${formatLifecycleDate(product.hostedServices.lastVerifiedAt)}`
    : 'Verification time unavailable';
  return product.softwareEntitlement.localUseAllowed ? formatLifecycleToken(product.hostedServices.state) : 'Not available';
}

function moduleStatus(product: ProProductState, extensionActive: boolean) {
  if (extensionActive) return product.agent.componentVersion ?? 'Healthy';
  return formatLifecycleToken(product.agent.state);
}

function extensionValue(version: string | null, digest: string | null) {
  if (!version && !digest) return 'Not available';
  return [version, digest].filter((value): value is string => Boolean(value)).join(' · ');
}

function formatPlan(value: string | null) { return value ? value.replaceAll('_', ' ').replace(/\b\w/g, (letter) => letter.toUpperCase()) : 'Not available'; }
function formatLifecycleToken(value: string) { return value.toLowerCase().replaceAll('_', ' ').replace(/^./, (letter) => letter.toUpperCase()); }
function formatLifecycleDate(value: string | null) { if (!value) return 'Not available'; const date = new Date(value); if (Number.isNaN(date.getTime())) return 'Not available'; return new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', year: 'numeric' }).format(date); }
function abbreviate(value: string) { return value.length > 36 ? `${value.slice(0, 14)}…${value.slice(-12)}` : value; }
async function copyLifecycleValue(value: string, label: string) { const result = await copyText(value); showActionNotification(result.ok ? { ok: true, severity: 'success', title: `${label} copied`, message: 'The value is ready to paste.' } : { ok: false, severity: 'warning', title: 'Copy unavailable', message: result.message }, `${label} copied`); }
function notify(title: string, message: string) { showActionNotification({ message, ok: true, severity: 'success', title }, title); }

function LoadingState() { return <PageShell><ProjectPanel aria-busy="true" className="grid min-h-80 place-items-center"><div className="flex items-center gap-3 text-sm text-slate-300" role="status"><LoaderCircle className="size-5 animate-spin text-cyan-200" />Loading extension status</div></ProjectPanel></PageShell>; }
function UnavailableState({ message, onRetry }: { message: string; onRetry: () => void }) { return <PageShell><ProjectPanel><h1 className="text-2xl font-black text-white">Pro status could not be loaded</h1><p className="mt-2 text-sm text-slate-400">{message} Community Edition remains available.</p><ProjectPrimaryButton className="mt-5" onClick={onRetry} type="button"><RefreshCw className="size-4" />Try again</ProjectPrimaryButton></ProjectPanel></PageShell>; }

export default ProPage;

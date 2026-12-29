import { isRecipeSource } from '@/types/discover';
import { useEffect, useState } from 'react';
import { Archive, Check, Cloud, Download, HardDrive, Info, Loader2, Wifi, LockKeyhole, PackageOpen, Settings2, TriangleAlert, type LucideIcon } from 'lucide-react';
import { CancelQueuedInstall } from '@/components/autark-os/CancelQueuedInstall';
import type { AutarkOsJob } from '@/types/jobs';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { ProjectDarkControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Checkbox } from '@/components/ui/checkbox';
import type { DiscoverInstallPreview, DiscoverSetupSchema } from '@/types/discover';
import type { MarketplaceApp } from '@/types/marketplace';
import { AppPermissions, CommunityHandoff, InstallCaution } from './MarketplaceAppInformation';
import { customizableInputs } from './MarketplaceAppSettingsDialog';

type InstallWizardProps = {
  app: MarketplaceApp;
  hasAppSettings: boolean;
  installLocked: boolean;
  installStatusMessage: string;
  installing: boolean;
  queuedJob?: AutarkOsJob;
  queueNext: boolean;
  installPreview: DiscoverInstallPreview | null;
  previewError: string;
  onRequestPlan: () => void;
  onInstall: () => Promise<boolean>;
  onOpenSettings: () => void;
  onOpenChange: (open: boolean) => void;
  open: boolean;
  setupAnswers: Record<string, unknown>;
  setupSchema: DiscoverSetupSchema;
};

const sectionIcons: Record<string, LucideIcon> = { create: PackageOpen, connect: LockKeyhole, protect: Cloud, check: Check, afterInstall: Info };

type InstallControlsProps = Omit<InstallWizardProps, 'open' | 'onOpenChange'>;

function PlanWarnings({ preview }: { preview: DiscoverInstallPreview | null }) {
  return preview?.warnings.map(warning => (
    <p className="text-xs leading-5 text-app-status-warning-text" key={warning.message}>{warning.message}</p>
  ));
}

export function InstallControls({ app, queuedJob, queueNext, installLocked, installStatusMessage, installing, installPreview, previewError,
  onRequestPlan, onInstall, onOpenSettings, setupAnswers, setupSchema, hasAppSettings }: InstallControlsProps) {
  const ready = Boolean(installPreview?.valid && installPreview.planId);
  const [acceptedPlan, setAcceptedPlan] = useState<string | null>(null);
  const community = isRecipeSource(installPreview?.policy?.source);
  const needsReview = community && acceptedPlan !== installPreview.planId;
  const blocked = installLocked || installing || !ready || needsReview;
  const reason = installing ? 'Installation is in progress.' : installStatusMessage || previewError
    || installPreview?.blockingIssues.map(issue => issue.message).join(' ')
    || (needsReview ? 'Review the recipe risks before installing.' : '')
    || (installPreview ? 'Check your installation settings.' : 'Checking installation…');
  const option = (id: string) => setupSchema.inputs.find(input => input.id === id)?.options
    .find(choice => choice.value === setupAnswers[id]);
  const access = option('accessMode');
  const backup = option('backupPolicy');
  const label = queuedJob ? 'Queued' : installing ? 'Installing...' : installLocked ? 'Install blocked' : queueNext ? 'Add to queue' : 'Install';

  return (
    <section aria-label="Installation settings" className="grid min-w-0 gap-2">
      {blocked && !installing && (!needsReview || installLocked || !ready) && <div role="status" className="text-sm text-muted-foreground">{reason}</div>}
      <PlanWarnings preview={installPreview} />
      {!installing && <AppPermissions app={app} plan={installPreview?.valid ? installPreview.technicalDetails : undefined} />}
      {community && !installing && <>
        <CommunityHandoff app={app} policy={installPreview.policy} />
        <label className="flex items-start gap-2 text-sm">
          <Checkbox checked={!needsReview && ready} disabled={!ready || installLocked}
            onCheckedChange={value => setAcceptedPlan(value === true ? installPreview.planId : null)} />
          I accept the risks and permissions for this {app.source} install.
        </label>
      </>}
      {previewError && <ProjectDarkControlButton onClick={onRequestPlan} type="button">Retry plan</ProjectDarkControlButton>}
      <DisabledAction disabled={blocked} reason={reason}>
        <ProjectPrimaryButton className="w-full" disabled={blocked} onClick={() => void onInstall()} type="button">
          {installing ? <Loader2 className="size-4 animate-spin" /> : <Download className="size-4" />}
          {label}
        </ProjectPrimaryButton>
      </DisabledAction>
      {queuedJob && <CancelQueuedInstall job={queuedJob} />}
      {installing && <p role="status" className="text-xs text-muted-foreground">Keep browsing. Follow progress in Activity.</p>}
      {hasAppSettings && !installing && <ProjectDarkControlButton onClick={onOpenSettings} type="button">
        <Settings2 className="size-4" /> Customize
      </ProjectDarkControlButton>}
      {!installing && <div className="grid gap-2 rounded-xl border border-border bg-muted/30 p-3 text-xs text-muted-foreground">
        <h4 className="font-semibold text-foreground">Installation settings</h4>
        {access && <p className="flex items-center gap-2"><Wifi className="size-4 shrink-0 text-app-accent" />{access.label}</p>}
        <p className="flex items-center gap-2"><HardDrive className="size-4 shrink-0 text-app-accent" />Managed storage</p>
        {backup && <p className="flex items-center gap-2"><Archive className="size-4 shrink-0 text-app-accent" />{backup.label}</p>}
        {access && <p>{access.description} No public link.</p>}
        {backup && backup.value !== 'disabled' && <p>{installPreview?.sections.find(section => section.id === 'protect')?.items[0]?.description}</p>}
        {ready && installPreview && <details>
          <summary className="cursor-pointer font-medium text-foreground">What will change</summary>
          {installPreview.sections.map(section => <div className="mt-2" key={section.id}>
            <strong>{section.title}</strong>
            {section.items.map(item => <p key={item.label}>{item.label} {item.description}</p>)}
          </div>)}
        </details>}
      </div>}
    </section>
  );
}

export function InstallWizard({ app, hasAppSettings, installLocked, installPreview, previewError, onRequestPlan, installStatusMessage, installing, onInstall, onOpenChange: setOpen, onOpenSettings, open, setupAnswers, setupSchema }: InstallWizardProps) {
  const [confirmed, setConfirmed] = useState(false);
  const planReady = installPreview?.valid === true && Boolean(installPreview.planId);
  const planMessage = previewError ? 'Could not check installation.' : !installPreview ? 'Checking installation…' : installPreview.blockingIssues.map(issue => issue.message).join(' ') || 'Review the installation again.';
  const installDisabled = installing || installLocked || !planReady || !confirmed;
  const installDisabledReason = installing
    ? `${app.name} is already installing.`
    : installLocked
      ? installStatusMessage || 'Resolve the blocked install state before continuing.'
      : !planReady ? planMessage : 'Confirm the install plan before starting.';

  useEffect(() => {
    if (open) {
      setConfirmed(false);
    }
  }, [app.id, open, setupAnswers, installPreview]);

  async function startInstall() {
    if (installDisabled) return;
    if (await onInstall()) setOpen(false);
  }

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogContent className="max-h-[88vh] overflow-y-auto border-sky-300/25 bg-app-overlay-panel text-slate-50 shadow-2xl shadow-slate-950/40 sm:max-w-xl">
        <DialogHeader className="pr-8">
          <p className="text-xs font-semibold uppercase tracking-wide text-cyan-100/65">Install plan</p>
          <DialogTitle className="text-2xl text-slate-50">Install {app.name}</DialogTitle>
          <DialogDescription className="text-sm leading-6 text-sky-100/70">Review how Autark-OS will set up this second copy. The existing service stays separate.</DialogDescription>
        </DialogHeader>

        <div className="grid gap-2">
          {installLocked && <InstallBlockedCard message={installStatusMessage} />}
          {isRecipeSource(installPreview?.policy?.source) && <PlanWarnings preview={installPreview} />}
          <AppPermissions app={app} plan={installPreview?.valid ? installPreview.technicalDetails : undefined} />
          <InstallCaution app={app} policy={installPreview?.policy} />
          {isRecipeSource(installPreview?.policy?.source) && <CommunityHandoff app={app} policy={installPreview.policy} />}
          {!planReady && <div className="grid gap-2 rounded-lg border border-border bg-muted p-3 text-sm" role="status">
            <p>{planMessage}</p>
            {previewError && <>
              <p className="text-muted-foreground">{previewError}</p>
              <ProjectDarkControlButton onClick={onRequestPlan} type="button">Retry plan</ProjectDarkControlButton>
            </>}
          </div>}
          {planReady && installPreview.sections.map(section => (
            <InstallPlanStep key={section.id} icon={sectionIcons[section.id] ?? Info} label={section.title}
              text={section.items.map(item => [item.label, item.description].filter(Boolean).join(' ')).join(' ')} />
          ))}
        </div>

        <InstallConfigurationCallout answers={setupAnswers} hasAppSettings={hasAppSettings} onOpenSettings={onOpenSettings} schema={setupSchema} />

        {installPreview?.warnings.length ? <InstallWarnings warnings={installPreview.warnings} /> : null}

        <label className="flex cursor-pointer items-start gap-2 rounded-xl border border-sky-300/15 bg-slate-950/25 p-3 text-xs leading-5 text-sky-100/70">
          <Checkbox aria-label="Confirm install plan" checked={confirmed} disabled={!planReady || installing || installLocked} className="mt-0.5 border-sky-300/35 data-checked:border-cyan-300 data-checked:bg-cyan-300 data-checked:text-slate-950" onCheckedChange={(checked) => setConfirmed(checked === true)} />
          <span>{isRecipeSource(installPreview?.policy?.source)
            ? 'I accept the ' + app.source + ' risks and permissions for this second copy.'
            : 'I understand Autark-OS will create and manage a second copy.'}</span>
        </label>

        <DialogFooter className="gap-2 border-sky-300/15 bg-slate-950/25">
          <ProjectDarkControlButton onClick={() => setOpen(false)} type="button">
            Cancel
          </ProjectDarkControlButton>
          <DisabledAction disabled={installDisabled} reason={installDisabledReason}>
            <ProjectPrimaryButton disabled={installDisabled} onClick={startInstall} type="button">
              <Check className="size-4" />
              {installing ? 'Installing...' : installLocked ? 'Install blocked' : 'Install app'}
            </ProjectPrimaryButton>
          </DisabledAction>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function InstallConfigurationCallout({ answers, hasAppSettings, onOpenSettings, schema }: { answers: Record<string, unknown>; hasAppSettings: boolean; onOpenSettings: () => void; schema: DiscoverSetupSchema }) {
  const settings = customizableInputs(schema, answers);

  return (
    <section className={hasAppSettings ? 'flex items-center justify-between gap-3 rounded-xl border border-violet-300/25 bg-violet-400/10 p-3' : 'rounded-xl border border-sky-300/15 bg-slate-950/25 p-3 text-xs leading-5 text-sky-100/65'}>
      {hasAppSettings ? <>
        <div>
          <p className="text-xs font-semibold text-violet-100">{settings.length} settings available</p>
          <p className="mt-0.5 text-xs leading-5 text-violet-100/70">Customize access, backups or app preferences.</p>
        </div>
        <ProjectDarkControlButton className="shrink-0 border-violet-300/25 bg-slate-950/25 text-violet-100 hover:border-violet-200/60 hover:text-white" onClick={onOpenSettings} size="sm" type="button">
          <Settings2 className="size-3.5" />
          Review
        </ProjectDarkControlButton>
      </> : 'No app-specific choices are needed. Autark-OS will use its safe defaults.'}
    </section>
  );
}

function InstallPlanStep({ icon: Icon, label, text }: { icon: LucideIcon; label: string; text: string }) {
  if (!text) return null;
  return (
    <div className="flex gap-3 rounded-xl border border-sky-300/15 bg-slate-950/25 p-3">
      <span className="grid size-7 shrink-0 place-items-center rounded-lg border border-cyan-300/25 bg-cyan-400/10 text-cyan-100"><Icon className="size-3.5" /></span>
      <div>
        <p className="text-sm font-semibold text-white">{label}</p>
        <p className="mt-1 text-xs leading-5 text-sky-100/65">{text}</p>
      </div>
    </div>
  );
}

function InstallWarnings({ warnings }: { warnings: DiscoverInstallPreview['warnings'] }) {
  return (
    <section className="rounded-xl border border-orange-400/40 bg-orange-500/10 p-4">
      <h4 className="font-semibold text-orange-100">Warnings and recovery notes</h4>
      <ul className="mt-3 grid gap-2 text-sm leading-6 text-orange-100">
        {warnings.map((warning) => <li key={`${warning.fieldId}-${warning.message}`}>{warning.message}</li>)}
      </ul>
    </section>
  );
}

function InstallBlockedCard({ message }: { message: string }) {
  return (
    <section className="rounded-lg border border-orange-400/40 bg-orange-500/10 p-4">
      <div className="flex items-start gap-3">
        <TriangleAlert className="mt-0.5 size-5 shrink-0 text-orange-200" />
        <div>
          <h4 className="font-bold text-slate-50">Install waiting</h4>
          <p className="mt-1 text-sm leading-6 text-slate-300">{message}</p>
        </div>
      </div>
    </section>
  );
}

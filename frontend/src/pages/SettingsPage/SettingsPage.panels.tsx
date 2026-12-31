import { AdminSecurityAPIClient } from '@/api/AdminSecurityAPIClient';
import { useAdminSessionControlsEnabled } from '@/contexts/AdminSessionContext';
import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription,
  AlertDialogFooter, AlertDialogHeader, AlertDialogTitle, AlertDialogTrigger,
} from '@/components/ui/alert-dialog';
import { Link } from 'react-router-dom';
import { AlertTriangle, CheckCircle2, Copy, HelpCircle, Server } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import { Input } from '@/components/ui/input';
import { Button } from '@/components/ui/button';
import {
  Popover,
  PopoverContent,
  PopoverDescription,
  PopoverHeader,
  PopoverTitle,
  PopoverTrigger,
} from '@/components/ui/popover';
import {
  Select as UiSelect,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { Switch } from '@/components/ui/switch';
import { ProjectLightControlButton } from '@/components/primitives/ProjectButtons';
import { cn } from '@/lib/utils';
import { showActionNotification } from '@/lib/actionNotifications';
import type { ManagedProject } from '@/repositories/applicationStateRepository.logic';
import type { ProjectSettings, ProjectVersionInfo, SystemDoctorStatus, SystemMetrics, SystemSetupCheck, SystemSetupStatus } from '@/types/system';
import type { SettingsSection } from './SettingsPage.sections';

type SettingHelp = {
  title: string;
  body: string;
  usedFor: string[];
  tip: string;
};

const settingHelp: Record<string, SettingHelp> = {
  deviceName: {
    title: 'Device name',
    body: 'This is the friendly name Autark-OS uses for this homelab device in the interface and generated labels.',
    usedFor: ['Dashboard display', 'Support bundles', 'Network identification', 'Future device discovery'],
    tip: 'Choose a name that is easy to recognize on your network.',
  },
  timeZone: {
    title: 'Time zone',
    body: 'Sets the local time shown for events in Activity.',
    usedFor: ['Activity timestamps'],
    tip: 'Select your local time zone to make past events easier to find.',
  },
  automaticRepairEnabled: {
    title: 'Automatic fixes',
    body: 'Autark can restart an app if Docker reports it unhealthy and you allow automatic restarts for that app.',
    usedFor: ['Automatic restarts', 'New app defaults'],
    tip: 'Manage each app in My Apps. Private link checks run separately.',
  },
};

type PanelProps = {
  draft: ProjectSettings;
  onUpdate: (update: Partial<ProjectSettings>) => void;
};

type SystemPanelProps = {
  checks: SystemSetupCheck[];
  copied: string | null;
  doctor: SystemDoctorStatus | null;
  metrics: SystemMetrics | null;
  onCopy: (value: string, id: string) => void;
  setup: SystemSetupStatus | null;
  version: ProjectVersionInfo | null;
};

export type SettingsPanelBySectionProps = {
  advancedChecks: SystemSetupCheck[];
  apps: ManagedProject[] | null;
  copied: string | null;
  doctor: SystemDoctorStatus | null;
  draft: ProjectSettings;
  metrics: SystemMetrics | null;
  onCopy: (value: string, id: string) => void;
  onUpdate: (update: Partial<ProjectSettings>) => void;
  requiredChecks: SystemSetupCheck[];
  sectionId: SettingsSection;
  setup: SystemSetupStatus | null;
  version: ProjectVersionInfo | null;
};

export function SettingsPanelBySection({ advancedChecks, apps, copied, doctor, draft, metrics, onCopy, onUpdate, requiredChecks, sectionId, setup, version }: SettingsPanelBySectionProps) {
  switch (sectionId) {
    case 'general':
      return <GeneralPanel draft={draft} onUpdate={onUpdate} />;
    case 'system':
      return <SystemPanel checks={requiredChecks} copied={copied} doctor={doctor} metrics={metrics} onCopy={onCopy} setup={setup} version={version} />;
    case 'applications':
      return <ApplicationsPanel apps={apps} draft={draft} onUpdate={onUpdate} />;
    case 'backups':
      return <BackupsPanel />;
    case 'storage':
      return <StoragePanel />;
    case 'network':
      return <NetworkPanel setup={setup} />;
    case 'remote-access':
      return <RemoteAccessPanel apps={apps} />;
    case 'security':
      return <SecurityPanel setup={setup} />;
    case 'advanced':
      return <AdvancedPanel checks={advancedChecks} copied={copied} doctor={doctor} metrics={metrics} onCopy={onCopy} setup={setup} version={version} />;
    default:
      return null;
  }
}

function GeneralPanel({ draft, onUpdate }: PanelProps) {
  return (
    <SettingsGroup description="Name your server and set its time zone." title="General">
      <SettingRow controlId="settings-device-name" helpId="deviceName" label="Device name" note="Shown in the sidebar and dashboard.">
        <Input className="h-11" id="settings-device-name" onChange={(event) => onUpdate({ deviceName: event.target.value })} value={draft.deviceName} />
      </SettingRow>
      <SettingRow controlId="settings-time-zone" helpId="timeZone" label="Time zone" note="Used for times in Activity Log.">
        <SettingsSelect id="settings-time-zone" value={draft.timeZone} onChange={(value) => onUpdate({ timeZone: value })} options={[['America/Chicago', '(UTC-06:00) Central Time'], ['America/New_York', '(UTC-05:00) Eastern Time'], ['America/Denver', '(UTC-07:00) Mountain Time'], ['America/Los_Angeles', '(UTC-08:00) Pacific Time'], ['UTC', 'UTC']]} />
      </SettingRow>
      <div className="project-decision rounded-xl p-4">
        <h3 className="text-xs font-semibold">Preview</h3>
        <div className="mt-3 flex items-center gap-3">
          <span className="grid size-10 shrink-0 place-items-center rounded-xl bg-cyan-800/10 text-cyan-900"><Server className="size-5" /></span>
          <div className="min-w-0"><p className="font-semibold">{draft.deviceName.trim() || 'Enter a name'}</p><p className="text-xs text-slate-600">{draft.timeZone}</p></div>
        </div>
      </div>
    </SettingsGroup>
  );
}

function SystemPanel({ checks, copied, doctor, metrics, onCopy, setup, version }: SystemPanelProps) {
  return (
    <SettingsGroup description="Core service behavior and host readiness." title="System">
      <ReadOnlyRow label="Run mode" note={`Active profiles: ${setup?.activeProfiles || 'default'}`} value={setup?.devMode ? 'Development' : 'Production'} />
      <ReadOnlyRow label="Autark-OS version" note={version?.buildSha ? `Build ${shortSha(version.buildSha)}` : 'Build metadata'} value={version?.version || 'Unknown'} />
      <ReadOnlyRow label="Readiness" note={doctor?.readiness.summary || 'First-boot readiness status.'} value={doctor?.readiness.headline || setup?.headline || 'Unknown'} />
      <ReadOnlyRow label="Backend API" note="Frontend API origin." value={window.location.origin} />
      <ReadOnlyRow label="Runtime folder" note="Where Autark-OS keeps its settings and local backups." value={metrics?.runtimeRoot || 'Unknown'} />
      <div className="grid gap-3">
        {checks.map((check) => <SetupCheckRow check={check} copied={copied} key={check.id} onCopy={onCopy} />)}
      </div>
    </SettingsGroup>
  );
}

function NetworkPanel({ setup }: { setup: SystemSetupStatus | null }) {
  return (
    <SettingsGroup description="Review local and private-network availability." title="Network">
      <ReadOnlyRow label="Tailscale" note="Used for private app links." value={setup?.tailscaleVersion || 'Not detected'} />
      <ReadOnlyRow label="Dashboard address" note="The address this browser is using." value={window.location.origin} />
    </SettingsGroup>
  );
}

function StoragePanel() {
  return (
    <SettingsGroup description="Docker stores saved folders on the server. Check the Docker drive for available space." title="Storage">
      <div className="pt-1">
        <Button asChild variant="outline"><Link to="/storage" target="_blank" rel="noopener noreferrer">Open Storage in a new tab</Link></Button>
      </div>
    </SettingsGroup>
  );
}

function BackupsPanel() {
  return (
    <SettingsGroup description="Save a copy now or schedule regular backups in Backups." title="Backups">
      <div className="space-y-3 text-sm leading-6 text-slate-600">
        <p>Each backup keeps the app’s settings, keys and saved folders on your backup drive. Removing an app keeps its backups.</p>
        <p>Keep a separate copy on another drive in case this one fails.</p>
        <Button asChild variant="outline"><Link to="/backups">Open Backups</Link></Button>
      </div>
    </SettingsGroup>
  );
}

function ApplicationsPanel({ apps, draft, onUpdate }: PanelProps & { apps: ManagedProject[] | null }) {
  const autoRepairApps = apps?.filter((app) => app.autoRepairEnabled).length;
  return (
    <SettingsGroup description="Configure app defaults and automatic management." title="Applications">
      <SettingRow controlId="settings-automatic-repair" helpId="automaticRepairEnabled" label="Automatic fixes" note="Allow restarts for unhealthy apps that have opted in. Turn this on by default for new apps. Existing app preferences stay unchanged.">
        <Switch className="data-checked:border-cyan-800 data-checked:bg-cyan-800 data-unchecked:bg-slate-400 [&_[data-slot=switch-thumb]]:bg-white" checked={draft.automaticRepairEnabled} id="settings-automatic-repair" onCheckedChange={(checked) => onUpdate({ automaticRepairEnabled: checked })} />
      </SettingRow>
      <ReadOnlyRow label="Repair coverage" note="Installed apps that allow automatic restarts." value={apps ? `${autoRepairApps}/${apps.length}` : 'App information unavailable'} />
      <ReadOnlyRow label="Startup grace" note="Newly started apps get time to boot before warnings appear." value="Enabled" />
    </SettingsGroup>
  );
}

function SecurityPanel({ setup }: { setup: SystemSetupStatus | null }) {
  const protectedSession = useAdminSessionControlsEnabled();
  const [busy, setBusy] = useState(false);

  async function logoutOthers() {
    setBusy(true);
    try {
      await AdminSecurityAPIClient.logoutOthers();
      showActionNotification({ ok: true, title: 'Other dashboard sessions ended', message: 'This browser is still signed in.' });
    } catch {
      showActionNotification({ ok: false, severity: 'error', title: 'Could not confirm sign-out', message: 'Other sessions may still be active. Check your connection and try again.' });
    } finally {
      setBusy(false);
    }
  }

  return (
    <SettingsGroup description="Configure security and access options." title="Security">
      <ReadOnlyRow label="Runtime user" note="Account running the backend." value={setup?.runAsUser || 'Unknown'} />
      <ReadOnlyRow label="Docker socket access" note="Required for Autark-OS to manage containers." value={setup?.dockerVersion ? 'Available' : 'Not detected'} />
      {protectedSession && <>
        <ReadOnlyRow label="Administrator sessions" note="Browser sessions expire after inactivity and end whenever the backend restarts." value="Protected cookie" />
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button variant="outline" disabled={busy}>{busy ? 'Signing out other sessions…' : 'Sign out other sessions'}</Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>Sign out other sessions?</AlertDialogTitle>
              <AlertDialogDescription>
                Keep this browser signed in and end all other Autark-OS administrator sessions, including command-line sessions.
                Anyone who knows the password can sign in again. Separate app logins and private network access stay active.
              </AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>Cancel</AlertDialogCancel>
              <AlertDialogAction onClick={() => void logoutOthers()}>Sign out other sessions</AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      </>}
      <ReadOnlyRow label="Lost password" note="Run this command on the Autark-OS server. It preserves apps, settings, and backups." value="sudo autark-os admin reset-password" />
    </SettingsGroup>
  );
}

function RemoteAccessPanel({ apps }: { apps: ManagedProject[] | null }) {
  const privateApps = apps?.filter((app) => app.audience === 'private' || app.audience === 'both').length;
  return (
    <SettingsGroup description="Private links require a connected Tailscale device." title="Remote Access">
      <Button asChild variant="outline"><Link to="/access?tab=advanced">Review private access</Link></Button>
      <ReadOnlyRow label="Private apps" note="Apps currently marked for private access." value={apps ? `${privateApps}` : 'App information unavailable'} />
    </SettingsGroup>
  );
}

function AdvancedPanel({ checks, copied, metrics, onCopy, setup, version }: SystemPanelProps) {
  return (
    <SettingsGroup description="Build and runtime details for troubleshooting." title="Advanced">
      <ReadOnlyRow label="Installed version" note={version?.buildDate ? `Built ${version.buildDate}` : 'Current Autark-OS build.'} value={version?.version || 'Unknown'} />
      <ReadOnlyRow label="Build" note="Used when sharing support details." value={version?.buildSha || 'Unknown'} />
      <ReadOnlyRow label="Backend port" note="Local API port." value={setup?.backendPort || 'Unknown'} />
      <ReadOnlyRow label="Install path" note="Where Autark-OS binaries are installed." value={version?.installPath || 'Unknown'} />
      <ReadOnlyRow label="Backend jar" note="Active backend artifact path." value={version?.backendJar || 'Unknown'} />
      <ReadOnlyRow label="Java" note="Backend runtime version." value={metrics?.javaVersion || 'Unknown'} />
      <ReadOnlyRow label="Processors" note="CPU processors visible to Autark-OS." value={metrics?.availableProcessors ?? 'Unknown'} />
      <div className="grid gap-3">
        {checks.map((check) => <SetupCheckRow check={check} copied={copied} key={check.id} onCopy={onCopy} />)}
      </div>
    </SettingsGroup>
  );
}

function SettingsGroup({ children, description, title }: { children: ReactNode; description: string; title: string }) {
  return (
    <section className="grid min-w-0 gap-4">
      {title !== 'General' && (
        <header>
          <h3 className="text-lg font-semibold tracking-tight">{title}</h3>
          <p className="mt-1 text-sm text-slate-600">{description}</p>
        </header>
      )}
      {children}
    </section>
  );
}

function SettingRow({ children, controlId, helpId, label, note }: { children: ReactNode; controlId: string; helpId: string; label: string; note: string }) {
  const help = settingHelp[helpId] || settingHelp.deviceName;
  return (
    <div className="grid min-w-0 gap-1.5">
      <div className="flex items-center gap-1">
        <label className="font-semibold" htmlFor={controlId}>{label}</label>
        <Popover>
          <PopoverTrigger asChild>
            <button aria-label={`About ${label}`} className="grid size-6 place-items-center rounded-full text-slate-600 hover:bg-slate-200" type="button">
              <HelpCircle className="size-4" />
            </button>
          </PopoverTrigger>
          <PopoverContent align="start" className="max-w-[calc(100vw-2rem)] gap-3">
            <PopoverHeader>
              <PopoverTitle>{help.title}</PopoverTitle>
              <PopoverDescription>{help.body}</PopoverDescription>
            </PopoverHeader>
            <ul className="ml-4 list-disc text-xs">{help.usedFor.map(item => <li key={item}>{item}</li>)}</ul>
            <p className="text-xs text-muted-foreground">{help.tip}</p>
          </PopoverContent>
        </Popover>
      </div>
      {children}
      <p className="text-xs leading-5 text-slate-600">{note}</p>
    </div>
  );
}

function ReadOnlyRow({ label, note, value }: { label: string; note: string; value: ReactNode }) {
  return (
    <div className="grid min-w-0 items-start gap-1.5 border-b border-slate-200 pb-3 sm:grid-cols-2 sm:gap-4">
      <div>
        <p className="font-semibold">{label}</p>
        <p className="mt-1 text-xs leading-5 text-slate-600">{note}</p>
      </div>
      <code className="min-w-0 select-all rounded-lg bg-slate-200/70 px-3 py-2 text-xs leading-5 wrap-anywhere">{value}</code>
    </div>
  );
}

function SettingsSelect({ id, onChange, options, value }: { id: string; onChange: (value: string) => void; options: Array<[string, string]>; value: string }) {
  return (
    <UiSelect onValueChange={onChange} value={value}>
      <SelectTrigger className="min-h-11 w-full border-slate-300 bg-white text-slate-900 dark:bg-white dark:hover:bg-slate-50" id={id}><SelectValue /></SelectTrigger>
      <SelectContent className="border-slate-200 bg-white text-slate-900">
        <SelectGroup>{options.map(([optionValue, label]) => <SelectItem className="focus:bg-sky-100 focus:text-slate-950" key={optionValue} value={optionValue}>{label}</SelectItem>)}</SelectGroup>
      </SelectContent>
    </UiSelect>
  );
}

function SetupCheckRow({ check, copied, onCopy }: { check: SystemSetupCheck; copied: string | null; onCopy: (value: string, id: string) => void }) {
  const Icon = check.status === 'ok' ? CheckCircle2 : AlertTriangle;
  return (
    <div className={cn('rounded-lg border p-4', check.status === 'ok' ? 'border-emerald-200 bg-emerald-50 text-emerald-900' : 'border-amber-200 bg-amber-50 text-amber-900')}>
      <div className="flex items-start gap-3">
        <Icon className="mt-0.5 size-5 shrink-0" />
        <div className="min-w-0 flex-1">
          <p className="font-bold text-slate-900">{check.label}</p>
          <p className="mt-1 text-sm text-slate-700">{check.message}</p>
          {check.detail && <p className="mt-2 break-words text-xs text-slate-600">{check.detail}</p>}
          {check.id === 'tailscale' && check.status !== 'ok' && <Button asChild variant="outline"><Link to="/access?tab=advanced">Review private access</Link></Button>}
          {check.id !== 'tailscale' && check.actionCommand && <ProjectLightControlButton className="mt-3 w-fit" onClick={() => onCopy(check.actionCommand || '', check.id)} size="sm" type="button"><Copy className="size-3.5" />{copied === check.id ? 'Copied' : check.actionLabel || 'Copy command'}</ProjectLightControlButton>}
        </div>
      </div>
    </div>
  );
}

function shortSha(value: string) {
  if (!value || value === 'development' || value === 'unknown') return value || 'unknown';
  return value.length > 12 ? value.slice(0, 12) : value;
}

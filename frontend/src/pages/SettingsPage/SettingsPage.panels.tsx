import { AdminSecurityAPIClient } from '@/api/AdminSecurityAPIClient';
import { useAdminSessionControlsEnabled } from '@/contexts/AdminSessionContext';
import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription,
  AlertDialogFooter, AlertDialogHeader, AlertDialogTitle, AlertDialogTrigger,
} from '@/components/ui/alert-dialog';
import { Link } from 'react-router-dom';
import { AlertTriangle, CheckCircle2, Copy, HelpCircle } from 'lucide-react';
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
import { ProjectDarkControlButton } from '@/components/primitives/ProjectButtons';
import { ProjectInset, ProjectPanel } from '@/components/primitives/Surface';
import { cn } from '@/lib/utils';
import { showActionNotification } from '@/lib/actionNotifications';
import type { AppRuntimeView } from '@/types/app';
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
    body: 'Lets Autark-OS attempt safe repairs such as restarting unhealthy apps or rebuilding missing private links.',
    usedFor: ['App guardian loop', 'Application stability', 'Private link repair'],
    tip: 'This governs automation and initializes new apps. Existing app preferences are preserved.',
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
  apps: AppRuntimeView[] | null;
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
      return <RemoteAccessPanel apps={apps} setup={setup} />;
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
      <SettingRow controlId="settings-device-name" helpId="deviceName" label="Device name" note="This name is used to identify your device on the network.">
        <Input className="max-w-md border-sky-400/30 bg-slate-950 text-slate-100" id="settings-device-name" onChange={(event) => onUpdate({ deviceName: event.target.value })} value={draft.deviceName} />
      </SettingRow>
      <SettingRow controlId="settings-time-zone" helpId="timeZone" label="Time zone" note="Used for timestamps in Activity.">
        <SettingsSelect id="settings-time-zone" value={draft.timeZone} onChange={(value) => onUpdate({ timeZone: value })} options={[['America/Chicago', '(UTC-06:00) Central Time'], ['America/New_York', '(UTC-05:00) Eastern Time'], ['America/Denver', '(UTC-07:00) Mountain Time'], ['America/Los_Angeles', '(UTC-08:00) Pacific Time'], ['UTC', 'UTC']]} />
      </SettingRow>
    </SettingsGroup>
  );
}

function SystemPanel({ checks, copied, doctor, metrics, onCopy, setup, version }: SystemPanelProps) {
  return (
    <SettingsGroup description="Core service behavior and host readiness." title="System">
      <ReadOnlyRow label="Run mode" note={`Active profiles: ${setup?.activeProfiles || 'default'}`} value={setup?.devMode ? 'Development' : 'Production'} />
      <ReadOnlyRow label="Autark-OS version" note={version?.buildSha ? `Build ${shortSha(version.buildSha)}` : 'Build metadata'} value={version?.version || 'Unknown'} />
      <ReadOnlyRow label="Readiness" note={doctor?.readiness.summary || 'First-boot readiness status.'} value={doctor?.readiness.headline || setup?.headline || 'Unknown'} />
      <ReadOnlyRow label="Backend API" note="Frontend API origin." value={apiOrigin(setup)} />
      <ReadOnlyRow label="Runtime folder" note="Where Autark-OS keeps its settings and local backups." value={metrics?.runtimeRoot || 'Unknown'} />
      <div className="mt-5 grid gap-3">
        {checks.map((check) => <SetupCheckRow check={check} copied={copied} key={check.id} onCopy={onCopy} />)}
      </div>
    </SettingsGroup>
  );
}

function NetworkPanel({ setup }: { setup: SystemSetupStatus | null }) {
  return (
    <SettingsGroup description="Review local and private-network availability." title="Network">
      <ReadOnlyRow label="Tailscale" note="Used for private app links." value={setup?.tailscaleVersion || 'Not detected'} />
      <ReadOnlyRow label="Local access URL" note="Base URL used for local web access." value={apiOrigin(setup)} />
    </SettingsGroup>
  );
}

function StoragePanel() {
  return (
    <SettingsGroup description="Docker stores saved folders on the server. Check the Docker drive for available space." title="Storage">
      <div className="p-4">
        <Button asChild variant="outline"><Link to="/storage" target="_blank" rel="noopener noreferrer">Open Storage in a new tab</Link></Button>
      </div>
    </SettingsGroup>
  );
}

function BackupsPanel() {
  return (
    <SettingsGroup description="App backups are manual. Make a new copy after important changes." title="Backups">
      <div className="space-y-3 p-4 text-sm leading-6">
        <p>In My Apps, choose Manage, stop the app and open Backup &amp; export. Create an encrypted backup, download it to another device and start the app again.</p>
        <p>Keep the password safe. To recover a copy, choose Restore app in My Apps.</p>
        <Button asChild variant="outline"><Link to="/apps" target="_blank" rel="noopener noreferrer">Open My Apps in a new tab</Link></Button>
      </div>
    </SettingsGroup>
  );
}

function ApplicationsPanel({ apps, draft, onUpdate }: PanelProps & { apps: AppRuntimeView[] | null }) {
  const autoRepairApps = apps?.filter((app) => app.settings?.autoRepairEnabled ?? true).length;
  return (
    <SettingsGroup description="Configure app defaults and automatic management." title="Applications">
      <SettingRow controlId="settings-automatic-repair" helpId="automaticRepairEnabled" label="Automatic fixes" note="Allow safe automatic repairs and initialize this preference for new apps. Existing app preferences stay unchanged.">
        <Switch checked={draft.automaticRepairEnabled} id="settings-automatic-repair" onCheckedChange={(checked) => onUpdate({ automaticRepairEnabled: checked })} />
      </SettingRow>
      <ReadOnlyRow label="Repair coverage" note="Installed apps currently allowing automatic fixes." value={apps ? `${autoRepairApps}/${apps.length}` : 'App information unavailable'} />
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
      <ReadOnlyRow label="Runtime user" note="The appliance backend runs as root." value={setup?.expectedUser || 'root'} />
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

function RemoteAccessPanel({ apps, setup }: { apps: AppRuntimeView[] | null; setup: SystemSetupStatus | null }) {
  const privateApps = apps?.filter((app) => app.settings?.tailscaleEnabled || app.desiredAccess?.mode === 'private' || app.desiredAccess?.mode === 'local-and-private').length;
  return (
    <SettingsGroup description="Configure secure access from your private devices." title="Remote Access">
      <Button asChild variant="outline"><Link to="/access?tab=advanced">Review private access</Link></Button>
      <ReadOnlyRow label="Tailscale version" note="Private links require a connected Tailscale device." value={setup?.tailscaleVersion || 'Not detected'} />
      <ReadOnlyRow label="Private apps" note="Apps currently marked for private access." value={apps ? `${privateApps}` : 'App information unavailable'} />
    </SettingsGroup>
  );
}

function AdvancedPanel({ checks, copied, metrics, onCopy, setup, version }: SystemPanelProps) {
  return (
    <SettingsGroup description="Low-level Autark-OS values for power users." title="Advanced">
      <div className="rounded-lg border border-cyan-300/25 bg-cyan-400/10 p-4 text-sm leading-6 text-cyan-100">
        Advanced details expose host checks, raw paths, and runtime facts for troubleshooting.
      </div>
      <ReadOnlyRow label="Installed version" note={version?.buildDate ? `Built ${version.buildDate}` : 'Current Autark-OS build.'} value={version?.version || 'Unknown'} />
      <ReadOnlyRow label="Build" note="Used when sharing support details." value={version?.buildSha || 'Unknown'} />
      <ReadOnlyRow label="Backend port" note="Local API port." value={setup?.backendPort || '8082'} />
      <ReadOnlyRow label="Install path" note="Where Autark-OS binaries are installed." value={version?.installPath || 'Unknown'} />
      <ReadOnlyRow label="Backend jar" note="Active backend artifact path." value={version?.backendJar || 'Unknown'} />
      <ReadOnlyRow label="Java" note="Backend runtime version." value={metrics?.javaVersion || 'Unknown'} />
      <ReadOnlyRow label="Processors" note="CPU processors visible to Autark-OS." value={`${metrics?.availableProcessors ?? 0}`} />
      <div className="mt-5 grid gap-3">
        {checks.map((check) => <SetupCheckRow check={check} copied={copied} key={check.id} onCopy={onCopy} />)}
      </div>
    </SettingsGroup>
  );
}

function SettingsGroup({ children, description, title }: { children: ReactNode; description: string; title: string }) {
  return (
    <ProjectPanel>
      <div className="mb-6">
        <h2 className="text-xl font-black text-white">{title}</h2>
        <p className="mt-2 text-sm text-slate-400">{description}</p>
      </div>
      <ProjectInset className="divide-y divide-sky-400/15 overflow-hidden p-0">
        {children}
      </ProjectInset>
    </ProjectPanel>
  );
}

function SettingRow({ children, controlId, helpId, label, note }: { children: ReactNode; controlId: string; helpId: string; label: string; note: string }) {
  const help = settingHelp[helpId] || settingHelp.deviceName;
  return (
    <div className="grid gap-3 px-4 py-4 md:grid-cols-[minmax(0,1fr)_minmax(260px,360px)_32px] md:items-center">
      <label htmlFor={controlId}>
        <span className="block text-sm font-bold text-white">{label}</span>
        <span className="mt-1 block text-xs leading-5 text-slate-400">{note}</span>
      </label>
      <div>{children}</div>
      <Popover>
        <PopoverTrigger asChild>
          <button aria-label={`About ${label}`} className="grid size-8 place-items-center rounded-lg border border-sky-400/25 bg-slate-900 text-sky-100/70 transition hover:border-cyan-300/45 hover:text-cyan-100" type="button">
            <HelpCircle data-icon="inline-start" />
          </button>
        </PopoverTrigger>
        <PopoverContent align="end" className="w-80 border-sky-400/30 bg-slate-900 p-3 text-slate-100 shadow-xl shadow-slate-950/30">
          <PopoverHeader>
            <PopoverTitle className="text-sm">{help.title}</PopoverTitle>
            <PopoverDescription className="text-xs leading-5 text-slate-400">{help.body}</PopoverDescription>
          </PopoverHeader>
          <div className="mt-3 rounded-lg border border-sky-400/25 bg-slate-800 p-3 text-xs text-slate-300">
            <p className="font-bold text-white">Used for</p>
            <ul className="mt-2 list-disc space-y-1 pl-4">{help.usedFor.map((item) => <li key={item}>{item}</li>)}</ul>
            <p className="mt-3 text-slate-400"><span className="font-bold text-slate-200">Tip:</span> {help.tip}</p>
          </div>
        </PopoverContent>
      </Popover>
    </div>
  );
}

function ReadOnlyRow({ label, note, value }: { label: string; note: string; value: ReactNode }) {
  return (
    <div className="grid gap-3 px-4 py-4 md:grid-cols-[minmax(0,1fr)_minmax(260px,360px)_32px] md:items-center">
      <div>
        <p className="text-sm font-bold text-white">{label}</p>
        <p className="mt-1 text-xs leading-5 text-slate-400">{note}</p>
      </div>
      <code className="block overflow-hidden text-ellipsis whitespace-nowrap rounded-lg border border-sky-400/25 bg-slate-950 px-3 py-2 text-sm text-slate-300">{value}</code>
      <span />
    </div>
  );
}

function SettingsSelect({ id, onChange, options, value }: { id: string; onChange: (value: string) => void; options: Array<[string, string]>; value: string }) {
  return (
    <UiSelect onValueChange={onChange} value={value}>
      <SelectTrigger className="h-10 w-full border-sky-400/30 bg-slate-950 text-slate-100" id={id}><SelectValue /></SelectTrigger>
      <SelectContent className="border-sky-400/30 bg-slate-950 text-slate-100 shadow-xl shadow-slate-950/30">
        <SelectGroup>{options.map(([optionValue, label]) => <SelectItem className="focus:bg-slate-800 focus:text-white" key={optionValue} value={optionValue}>{label}</SelectItem>)}</SelectGroup>
      </SelectContent>
    </UiSelect>
  );
}

function SetupCheckRow({ check, copied, onCopy }: { check: SystemSetupCheck; copied: string | null; onCopy: (value: string, id: string) => void }) {
  const Icon = check.status === 'ok' ? CheckCircle2 : AlertTriangle;
  return (
    <div className={cn('rounded-lg border p-4', check.status === 'ok' ? 'border-emerald-300/20 bg-emerald-500/10 text-emerald-100' : 'border-orange-300/30 bg-orange-500/10 text-orange-100')}>
      <div className="flex items-start gap-3">
        <Icon className="mt-0.5 size-5 shrink-0" />
        <div className="min-w-0 flex-1">
          <p className="font-bold text-white">{check.label}</p>
          <p className="mt-1 text-sm text-slate-300">{check.message}</p>
          {check.detail && <p className="mt-2 break-words text-xs text-slate-500">{check.detail}</p>}
          {check.id === 'tailscale' && check.status !== 'ok' && <Button asChild variant="outline"><Link to="/access?tab=advanced">Review private access</Link></Button>}
          {check.id !== 'tailscale' && check.actionCommand && <ProjectDarkControlButton className="mt-3 w-fit" onClick={() => onCopy(check.actionCommand || '', check.id)} size="sm" type="button"><Copy className="size-3.5" />{copied === check.id ? 'Copied' : check.actionLabel || 'Copy command'}</ProjectDarkControlButton>}
        </div>
      </div>
    </div>
  );
}

function apiOrigin(setup: SystemSetupStatus | null) {
  const configured = import.meta.env.VITE_AUTARK_OS_BACKEND_URL as string | undefined;
  if (configured) return configured;
  return `${window.location.protocol}//${window.location.hostname}:${setup?.backendPort || '8082'}`;
}

function shortSha(value: string) {
  if (!value || value === 'development' || value === 'unknown') return value || 'unknown';
  return value.length > 12 ? value.slice(0, 12) : value;
}

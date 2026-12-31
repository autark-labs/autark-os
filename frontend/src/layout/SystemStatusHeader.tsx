import { useRef, useState, type ReactNode } from 'react';
import { Boxes, Check, CircleAlert, ExternalLink, Loader2, Server, Settings } from 'lucide-react';
import { Link, useLocation } from 'react-router-dom';
import { AdminSessionControl } from '@/components/autark-os/AdminSessionControl';
import { AppBrowserLink } from '@/components/autark-os/AppBrowserLink';
import { ApplicationStateNotice } from '@/components/autark-os/ApplicationStateNotice';
import { NotificationCenterPopover } from '@/components/autark-os/NotificationCenter';
import { TailscaleControlPopover } from '@/components/autark-os/TailscaleControlPopover';
import { ThemeSelectorPopover } from '@/components/autark-os/ThemeSelectorPopover';
import { Button } from '@/components/ui/button';
import { Popover, PopoverContent, PopoverDescription, PopoverTitle, PopoverTrigger } from '@/components/ui/popover';
import { useSettingsDialog } from '@/contexts/SettingsDialogContext';
import { cn } from '@/lib/utils';
import { useSystemDoctorQuery } from '@/repositories/systemRepository';
import type { SystemSetupCheck } from '@/types/system';
import { useServerIdentity } from './useServerIdentity';

function SystemStatusHeader({ children, desktop }: { children: ReactNode; desktop: boolean }) {
  const doctor = useSystemDoctorQuery();
  const { openSettings } = useSettingsDialog();
  const { pathname } = useLocation();
  const docker = doctor.data?.checks.find(check => check.id === 'docker');

  return (
    <header aria-label="System status" className="shell-header flex h-[58px] items-center border-b border-white/10 sm:gap-1 xl:gap-2">
      {children}
      <ServerStatus key={pathname} desktop={desktop} doctor={doctor} />
      <ApplicationStateNotice compact className="shell-action" />
      <div className="ml-auto flex shrink-0 items-center sm:gap-1 xl:gap-2">
        {desktop ? <>
          <DockerStatus check={docker} loading={doctor.isLoading} failed={doctor.isError} />
          <TailscaleControlPopover className="shell-action" />
        </> : (
          <button aria-label="Open settings" className="shell-action" onClick={() => openSettings()} type="button"><Settings /></button>
        )}
        <ThemeSelectorPopover className="shell-action" />
        {desktop && <AdminSessionControl className="shell-action" compact />}
        <span aria-hidden className="mx-1 hidden h-5 w-px bg-white/10 sm:block" />
        <NotificationCenterPopover />
      </div>
    </header>
  );
}

function useStatusPopover() {
  const { openSettings } = useSettingsDialog();
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);

  function showSettings(group: 'general' | 'advanced') {
    // The settings dialog restores focus to its opener. The popover button will unmount.
    trigger.current?.focus();
    setOpen(false);
    openSettings(group);
  }

  return { open, setOpen, trigger, showSettings };
}

function ServerStatus({ desktop, doctor }: { desktop: boolean; doctor: ReturnType<typeof useSystemDoctorQuery> }) {
  const { deviceName, versionLabel, mode, setupLabel } = useServerIdentity();
  const { open, setOpen, trigger, showSettings } = useStatusPopover();
  const checks = doctor.data?.checks ?? [];
  const unavailable = doctor.isError || !checks.length;
  const label = doctor.isLoading ? 'Checking' : unavailable ? 'Checks unavailable' : 'Online';
  const reviewCount = checks.filter(check => check.status !== 'ok').length;
  const reviewLabel = reviewCount ? reviewCount + (reviewCount === 1 ? ' check to review' : ' checks to review')
    : doctor.data?.status === 'needs_attention' ? 'Review checks' : null;
  const description = [deviceName, label, !unavailable && reviewLabel].filter(Boolean).join(' · ');
  const checked = doctor.data?.checkedAt && formatCheckedAt(doctor.data.checkedAt);

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <button ref={trigger} className="shell-action shell-server" type="button" aria-label="Open system status"
          aria-description={description} title={[description, checked].filter(Boolean).join(' · ')}>
          <Server className="hidden shrink-0 min-[375px]:block" />
          <span className="truncate font-semibold">{deviceName}</span>
          <span className={cn('flex shrink-0 items-center gap-1.5 text-xs',
            doctor.isLoading ? 'text-slate-400' : unavailable ? 'text-amber-200' : 'text-emerald-300')}>
            {unavailable && !doctor.isLoading ? <CircleAlert className="size-4" /> : <span className="size-1.5 rounded-full bg-current" />}
            <span className="hidden min-[480px]:inline">{label}</span>
          </span>
          {!unavailable && reviewLabel && (
            <span className="flex shrink-0 items-center gap-1.5 text-xs text-amber-200">
              <CircleAlert className="size-4" />
              <span className="hidden xl:inline">{reviewLabel}</span>
            </span>
          )}
        </button>
      </PopoverTrigger>
      <PopoverContent aria-label="System status" align="start" collisionPadding={10}
        className="max-h-[var(--radix-popover-content-available-height)] w-[min(94vw,24rem)] gap-4 overflow-y-auto overscroll-contain rounded-2xl bg-app-panel p-4 text-slate-50 [overflow-wrap:anywhere]">
        <div>
          <PopoverTitle className="font-semibold">System status</PopoverTitle>
          <p className="mt-1 text-sm">{description}</p>
          <PopoverDescription className="mt-1 text-xs text-slate-300">{versionLabel} {mode && ' · ' + mode} · {setupLabel}</PopoverDescription>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-slate-300">
          {checked && <span>{checked}</span>}
          <Button size="sm" variant="outline" disabled={doctor.isFetching} onClick={() => void doctor.refetch()}>Refresh status</Button>
        </div>
        {unavailable && !doctor.isLoading && <p role="status" className="text-sm text-amber-200">
          {checks.length ? 'Refresh failed. Showing the last confirmed checks.' : 'Server checks are unavailable. Try refreshing.'}
        </p>}
        {!desktop && <div className="flex flex-wrap items-center justify-between gap-2">
          <span>Private access</span><TailscaleControlPopover align="end" triggerLabel="compact" />
        </div>}
        {checks.length > 0 && <div className="divide-y divide-white/10 rounded-xl bg-white/5 px-3">
          {checks.map(check => (
            <div className="py-2.5" key={check.id}>
              <div className="flex items-baseline justify-between gap-2">
                <span className="font-medium">{check.label || check.id}</span>
                <span className={cn('text-xs', check.status === 'ok' ? 'text-emerald-300' : 'text-amber-200')}>
                  {check.status === 'ok' ? 'Ready' : check.status === 'neutral' ? 'Unknown' : 'Check'}
                </span>
              </div>
              <p className="mt-1 text-xs leading-5 text-slate-300">{check.message}</p>
            </div>
          ))}
        </div>}
        <div className="flex flex-wrap gap-2">
          <Button asChild size="sm"><Link to="/diagnostics" onClick={() => setOpen(false)}>Diagnostics</Link></Button>
          <Button variant="outline" size="sm" onClick={() => showSettings('general')}>Settings</Button>
          {!desktop && <AdminSessionControl />}
        </div>
      </PopoverContent>
    </Popover>
  );
}

function DockerStatus({ check, loading, failed }: { check?: SystemSetupCheck; loading: boolean; failed: boolean }) {
  const { open, setOpen, trigger, showSettings } = useStatusPopover();
  const healthy = !failed && check?.status === 'ok';
  const unavailable = failed || !check;
  const label = loading ? 'Checking' : unavailable ? 'Unavailable' : healthy ? 'Ready' : 'Needs setup';

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <button ref={trigger} className="shell-action" type="button" aria-label={'Docker: ' + label} title={'Docker · ' + label}>
          <Boxes />Docker
          {healthy ? <Check className="size-4 text-emerald-300" /> :
            loading ? <Loader2 className="size-4 animate-spin motion-reduce:animate-none" /> :
              <CircleAlert className="size-4 text-amber-200" />}
        </button>
      </PopoverTrigger>
      <PopoverContent align="end" collisionPadding={10} className="max-h-[var(--radix-popover-content-available-height)] w-[22rem] gap-3 overflow-auto rounded-2xl bg-app-panel p-4 text-slate-50">
        <PopoverTitle>Docker {label.toLowerCase()}</PopoverTitle>
        <PopoverDescription className="text-sm text-slate-300">
          {loading ? 'Checking Docker…' : unavailable ? 'Open system status to retry the checks.' : healthy
            ? 'Docker is reachable and ready for Discover installs.'
            : 'Docker is required before Autark-OS can install and run apps.'}
        </PopoverDescription>
        {check && <div className="space-y-2 rounded-xl bg-white/5 p-3 text-xs leading-5 [overflow-wrap:anywhere]">
          {failed && <p className="text-amber-200">Last confirmed check</p>}
          <p>{check.message}</p>
          {check.detail && <p className="text-slate-300">{check.detail}</p>}
          {check.status !== 'ok' && <code className="block select-all rounded-lg bg-slate-950 p-2">{check.actionCommand || 'autark-os doctor'}</code>}
        </div>}
        <div className="flex flex-wrap items-center gap-2">
          <Button asChild size="sm"><Link to="/diagnostics" onClick={() => setOpen(false)}>{unavailable ? 'Diagnostics' : healthy ? 'View details' : 'Set up'}</Link></Button>
          <Button size="sm" variant="outline" onClick={() => showSettings('advanced')}>Settings</Button>
          <Button asChild size="sm" variant="outline">
            <AppBrowserLink href="https://docs.docker.com/engine/" rel="noreferrer" target="_blank">
              Docker docs <ExternalLink data-icon="inline-end" />
            </AppBrowserLink>
          </Button>
        </div>
      </PopoverContent>
    </Popover>
  );
}

function formatCheckedAt(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return null;
  return 'Checked ' + date.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });
}

export default SystemStatusHeader;

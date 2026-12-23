import { CheckCircle2, CircleAlert, Settings } from 'lucide-react';
import { Link } from 'react-router-dom';
import { NotificationCenterPopover } from '@/components/autark-os/NotificationCenter';
import { TailscaleControlPopover } from '@/components/autark-os/TailscaleControlPopover';
import { AdminSessionControl } from '@/components/autark-os/AdminSessionControl';
import { ApplicationStateNotice } from '@/components/autark-os/ApplicationStateNotice';
import { ThemeSelectorPopover } from '@/components/autark-os/ThemeSelectorPopover';
import { Button } from '@/components/ui/button';
import {
  Sheet,
  SheetClose,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
  SheetTrigger,
} from '@/components/ui/sheet';
import { useSettingsDialog } from '@/contexts/SettingsDialogContext';
import { cn } from '@/lib/utils';
import { useSystemDoctorQuery } from '@/repositories/systemRepository';
function MobileAppBar() {
  const { openSettings } = useSettingsDialog();
  const doctorQuery = useSystemDoctorQuery();
  const checks = doctorQuery.data?.checks ?? [];
  const issueCount = checks.filter((check) => check.status !== 'ok').length;
  const statusLabel = doctorQuery.isError ? 'Status unavailable' : doctorQuery.isLoading ? 'Checking' : issueCount ? 'Needs attention' : 'Ready';
  const statusTone = doctorQuery.isError || issueCount ? 'warning' : 'success';

  return (
    <div className="sticky top-0 z-30 flex min-h-14 items-center justify-between gap-3 border-b border-sky-400/25 bg-slate-950 px-4 text-slate-50 shadow-xl shadow-slate-950/30 lg:hidden">
      <ApplicationStateNotice className="max-w-44 shrink [&>span]:max-sm:hidden [&>svg:last-child]:max-sm:hidden" />

      <div className="flex shrink-0 items-center gap-2">
        <NotificationCenterPopover compact />
        <Button aria-label="Open settings" className="border-sky-400/30 bg-slate-900 text-sky-50 hover:bg-slate-800 hover:text-white" onClick={() => openSettings()} size="sm" type="button" variant="outline">
          <Settings className="size-4" />
        </Button>
        <ThemeSelectorPopover className="px-2" />
        <Sheet>
          <SheetTrigger asChild>
            <Button aria-label="Open system status" className="border-sky-400/30 bg-slate-900 text-sky-50 hover:bg-slate-800 hover:text-white" size="sm" type="button" variant="outline">
              {statusTone === 'success' ? <CheckCircle2 className="size-4" /> : <CircleAlert className="size-4" />}
              <span className="sr-only">Status</span>
            </Button>
          </SheetTrigger>
          <SheetContent className="w-[min(92vw,22rem)] overflow-y-auto border-sky-400/25 bg-slate-950 p-0 text-slate-50" side="right">
            <SheetHeader className="border-b border-sky-400/25 p-4">
              <SheetTitle className="text-white">System status</SheetTitle>
              <SheetDescription>Autark-OS health and private access.</SheetDescription>
            </SheetHeader>
            <div className="grid gap-4 p-4">
              <div className={cn(
                'rounded-xl border p-3',
                statusTone === 'success' && 'border-cyan-300/35 bg-cyan-400/10',
                statusTone === 'warning' && 'border-orange-400/35 bg-orange-500/10',
              )}>
                <p className="m-0 text-xs font-black uppercase tracking-normal text-slate-400">Current state</p>
                <p className="m-0 mt-1 text-base font-black text-white">{statusLabel}</p>
                <p className="m-0 mt-1 text-sm text-slate-300">
                  {doctorQuery.isError ? 'Current health could not be checked.' : doctorQuery.isLoading ? 'Checking this server.' : issueCount ? `${issueCount} setup check${issueCount === 1 ? '' : 's'} need attention.` : 'Autark-OS is ready for core app flows.'}
                </p>
              </div>

              <div className="rounded-xl border border-sky-400/25 bg-slate-900 p-3">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <p className="m-0 text-xs font-black uppercase tracking-normal text-slate-400">Private access</p>
                    <p className="m-0 mt-1 text-sm text-slate-300">Check or manage secure Tailscale access without leaving mobile navigation.</p>
                  </div>
                  <TailscaleControlPopover align="start" className="shrink-0" triggerLabel="compact" />
                </div>
              </div>

              {checks.length > 0 && (
                <div className="grid gap-2">
                  {checks.slice(0, 4).map((check) => (
                    <div className="rounded-lg border border-sky-400/20 bg-slate-900 p-3" key={check.id}>
                      <div className="flex items-center justify-between gap-3">
                        <p className="m-0 text-sm font-semibold text-white">{check.label || check.id}</p>
                        <span className={cn('rounded-full px-2 py-0.5 text-xs font-bold', check.status === 'ok' ? 'bg-cyan-400/10 text-cyan-200' : 'bg-orange-500/10 text-orange-200')}>{check.status === 'ok' ? 'Ready' : 'Check'}</span>
                      </div>
                      <p className="m-0 mt-1 text-xs text-slate-400">{check.message}</p>
                    </div>
                  ))}
                </div>
              )}

              <div className="grid grid-cols-2 gap-2">
                <Button asChild className="border-sky-400/30 bg-slate-900 text-sky-50 hover:bg-slate-800 hover:text-white" size="sm" variant="outline">
                  <SheetClose asChild><Link to="/diagnostics">Diagnostics</Link></SheetClose>
                </Button>
                <Button className="border-sky-400/30 bg-slate-900 text-sky-50 hover:bg-slate-800 hover:text-white" onClick={() => openSettings()} size="sm" type="button" variant="outline">Settings</Button>
              </div>
              <AdminSessionControl className="w-full" />
            </div>
          </SheetContent>
        </Sheet>
      </div>
    </div>
  );
}

export default MobileAppBar;

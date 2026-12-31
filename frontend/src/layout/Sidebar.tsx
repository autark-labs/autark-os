import { useState } from 'react';
import { ChevronRight, Menu, Settings } from 'lucide-react';
import { Sheet, SheetContent, SheetTitle, SheetTrigger } from '@/components/ui/sheet';
import { useSettingsDialog } from '@/contexts/SettingsDialogContext';
import { cn } from '@/lib/utils';
import { ApplianceNavigation } from './ApplianceNavigation';
import { useServerIdentity } from './useServerIdentity';

type NavigationProps = {
  advanced: boolean;
  onToggle: () => void;
};

export function MobileNavigation(props: NavigationProps) {
  const [open, setOpen] = useState(false);
  return (
    <Sheet open={open} onOpenChange={setOpen}>
      <SheetTrigger asChild>
        <button type="button" aria-label="Open navigation" className="shell-action"><Menu /></button>
      </SheetTrigger>
      <SheetContent side="left" aria-describedby={undefined} className="gap-0 overflow-hidden border-white/10 p-0 data-[side=left]:w-[min(85vw,16rem)]">
        <SheetTitle className="sr-only">Navigation</SheetTitle>
        <Sidebar {...props} collapsed={false} onNavigate={() => setOpen(false)} />
      </SheetContent>
    </Sheet>
  );
}

function Sidebar({ collapsed, ...navigation }: NavigationProps & { collapsed: boolean; onNavigate?: () => void }) {
  const { openSettings } = useSettingsDialog();
  const { deviceName, versionLabel, setupLabel } = useServerIdentity();

  return (
    <div className="shell-sidebar flex h-full min-h-0 flex-col gap-5 px-3 py-4 text-slate-50">
      <div className={cn('flex shrink-0 items-center gap-2.5', collapsed ? 'justify-center' : 'px-2')}>
        <span className="grid size-9 place-items-center rounded-xl bg-linear-to-br from-cyan-100 to-cyan-300 text-lg font-extrabold text-slate-950">A</span>
        <span className={collapsed ? 'sr-only' : 'text-lg font-bold tracking-tight'}>Autark-OS</span>
      </div>
      <ApplianceNavigation {...navigation} collapsed={collapsed} />
      <button type="button" aria-label="Open settings" onClick={() => openSettings()}
        title={['Settings', deviceName, versionLabel, setupLabel].join(' · ')}
        className={cn('mt-auto flex shrink-0 items-center gap-2 rounded-xl border border-white/10 bg-white/5 text-left hover:bg-white/10 focus-visible:ring-2 focus-visible:ring-cyan-300',
          collapsed ? 'justify-center py-2' : 'px-2 py-3')}>
        <span className="grid size-9 shrink-0 place-items-center rounded-xl bg-cyan-300/10 text-cyan-200"><Settings className="size-[18px]" /></span>
        {!collapsed && <>
          <span className="min-w-0">
            <span className="block truncate text-[13px] font-semibold">{deviceName}</span>
            <span className="block text-[11px] text-slate-400 [overflow-wrap:anywhere]">{versionLabel}</span>
          </span>
          <ChevronRight className="ml-auto size-3.5 shrink-0 text-slate-400" />
        </>}
      </button>
    </div>
  );
}

export default Sidebar;

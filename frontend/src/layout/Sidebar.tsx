import { useState } from 'react';
import { ChevronRight, GitBranch, Globe, Menu, Settings } from 'lucide-react';
import { Sheet, SheetContent, SheetTitle, SheetTrigger } from '@/components/ui/sheet';
import { useSettingsDialog } from '@/contexts/SettingsDialogContext';
import { cn } from '@/lib/utils';
import { AutarkLogo } from './Brand';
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
      <SheetContent side="left" aria-describedby={undefined} className="gap-0 overflow-hidden border-white/10 p-0 data-[side=left]:w-[min(85vw,16rem)]"
        onEscapeKeyDown={event => {
          // Radix handles Escape before the browser dismisses the native intro.
          const intro = event.target instanceof Element && event.target.closest('dialog[open]');
          if (intro instanceof HTMLDialogElement) {
            event.preventDefault();
            intro.close();
          }
        }}>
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
      <AutarkLogo compact={collapsed} className={cn('mx-auto h-9', collapsed ? 'w-9' : 'w-full max-w-40')} />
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
      <nav aria-label="Project links" className={cn('-mt-3 flex shrink-0 items-center justify-evenly', collapsed && 'flex-col')}>
        {[
          { label: 'GitHub', title: 'Autark-OS on GitHub', href: 'https://github.com/autark-labs/autark-os', Icon: GitBranch },
          { label: 'Website', title: 'Autark-OS website', href: 'https://www.autarklabs.com/projects/autark-os', Icon: Globe },
        ].map(({ label, title, href, Icon }) => (
          <a key={href} aria-label={title} title={title} href={href} target="_blank" rel="noopener noreferrer"
            className="inline-flex min-h-9 min-w-9 items-center justify-center gap-1.5 rounded-lg px-2 text-xs font-medium text-slate-400 hover:bg-white/5 hover:text-white focus-visible:outline-cyan-300">
            <Icon aria-hidden="true" className="size-4" />
            {!collapsed && label}
          </a>
        ))}
      </nav>
    </div>
  );
}

export default Sidebar;

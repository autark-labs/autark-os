import { useEffect, useState, type ReactNode } from 'react';
import { ChevronLeft, ChevronRight, Settings } from 'lucide-react';
import { SystemAPIClient } from '@/api/SystemAPIClient';
import { useProjectSettings } from '@/contexts/ProjectSettingsContext';
import { useSettingsDialog } from '@/contexts/SettingsDialogContext';
import { cn } from '@/lib/utils';
import type { ProjectVersionInfo, SystemSetupStatus } from '@/types/system';
type SidebarProps = {
  children: ReactNode;
  collapsed: boolean;
  onToggleCollapse: () => void;
};

function Sidebar({ children, collapsed, onToggleCollapse }: SidebarProps) {
  const { settings } = useProjectSettings();
  const { openSettings } = useSettingsDialog();
  const [version, setVersion] = useState<ProjectVersionInfo | null>(null);
  const [setup, setSetup] = useState<SystemSetupStatus | null>(null);

  useEffect(() => {
    let ignore = false;

    Promise.allSettled([
      SystemAPIClient.version(),
      SystemAPIClient.setupStatus(),
    ]).then(([versionResult, setupResult]) => {
      if (ignore) {
        return;
      }
      if (versionResult.status === 'fulfilled') {
        setVersion(versionResult.value);
      }
      if (setupResult.status === 'fulfilled') {
        setSetup(setupResult.value);
      }
    });

    return () => {
      ignore = true;
    };
  }, []);

  const setupReady = setup?.status === 'ready' || setup?.status === 'ready_with_notes';
  const deviceName = settings?.deviceName || setup?.runAsUser || 'Autark-OS';
  const versionLabel = version?.version ? `v${version.version}` : 'Version unknown';

  return (
    <aside className={cn(
      'z-30 hidden h-screen flex-col border-r border-sky-400/25 bg-slate-950 text-slate-50 shadow-xl shadow-slate-950/30 transition-[padding] duration-300 lg:sticky lg:top-0 lg:flex',
      collapsed ? 'items-center p-2' : 'p-3',
    )}>
      <div className={cn('mb-4 flex w-full items-center gap-3 lg:mb-6', collapsed ? 'px-0 lg:justify-center' : 'px-2')}>
        <div className={cn('grid place-items-center rounded-lg border border-cyan-300/35 bg-cyan-300 font-black text-slate-950 shadow-lg shadow-cyan-950/30', collapsed ? 'size-9 text-sm' : 'size-10')}>
          A
        </div>
        {!collapsed && <div className="min-w-0">
          <p className="m-0 text-xs font-semibold text-cyan-200">Autark-OS</p>
          <h1 className="m-0 text-base font-bold leading-none text-white">Console</h1>
        </div>}
      </div>

      <button
        aria-label={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
        className={cn(
          'mb-5 hidden items-center justify-center rounded-lg border border-sky-400/30 bg-slate-900 text-sky-100/70 transition hover:border-cyan-300/45 hover:bg-slate-800 hover:text-white focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-300 lg:inline-flex',
          collapsed ? 'size-9' : 'h-8 w-full gap-2',
        )}
        onClick={onToggleCollapse}
        title={collapsed ? 'Expand sidebar' : 'Collapse sidebar'}
        type="button"
      >
        {collapsed ? <ChevronRight className="size-4" /> : <ChevronLeft className="size-4" />}
        {!collapsed && <span className="text-xs font-semibold">Collapse</span>}
      </button>

      {children}

      {collapsed ? (
        <div className="mt-6 hidden gap-3 lg:mt-auto lg:grid">
          <button
            aria-label="Open settings"
            className="grid size-9 place-items-center rounded-lg border border-sky-400/30 bg-slate-900 text-sky-100 transition hover:border-cyan-300/45 hover:bg-slate-800 hover:text-white focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-300"
            onClick={() => openSettings()}
            title="Settings"
            type="button"
          >
            <Settings className="size-4" />
          </button>
          <div className={cn('mx-auto size-2 rounded-full', setupReady ? 'bg-cyan-300 shadow-lg shadow-cyan-400/30' : 'bg-orange-500 shadow-lg shadow-orange-500/30')} title={setupReady ? 'Ready for your apps' : 'Setup needs attention'} />
        </div>
      ) : <div className="mt-6 hidden rounded-xl border border-sky-400/25 bg-slate-900 p-3 shadow-lg shadow-slate-950/20 lg:mt-auto lg:block">
          <div className="flex items-start gap-3">
          <button
            aria-label="Open settings"
            className="grid size-9 shrink-0 place-items-center rounded-lg border border-cyan-300/25 bg-cyan-400/10 text-cyan-200 transition hover:bg-cyan-400/20 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cyan-300"
            onClick={() => openSettings()}
            title="Settings"
            type="button"
          >
            <Settings className="size-4" />
          </button>
          <div className="min-w-0">
            <div className="grid gap-1">
              <span className="truncate text-sm font-bold text-white">{deviceName}</span>
              <span className="truncate text-xs font-semibold text-slate-300">{versionLabel}</span>
            </div>
            <p className="mt-1 truncate text-xs text-slate-400">{setup?.devMode ? 'Development mode' : 'Autark-OS appliance'}</p>
          </div>
        </div>
        <div className="mt-3 grid gap-2 rounded-lg border border-sky-400/20 bg-slate-800 p-2 text-xs text-slate-300">
          <div className="flex items-center gap-2">
            <span className={cn('size-2 rounded-full', setupReady ? 'bg-cyan-300 shadow-lg shadow-cyan-400/30' : 'bg-orange-500 shadow-lg shadow-orange-500/30')} />
            <span>{setupReady ? 'Ready for your apps' : 'Setup needs attention'}</span>
          </div>
        </div>
      </div>}
    </aside>
  );
}

export default Sidebar;

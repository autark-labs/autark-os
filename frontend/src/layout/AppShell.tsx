import { Outlet } from 'react-router-dom';
import { useState, useSyncExternalStore } from 'react';
import { PanelLeft } from 'lucide-react';
import { AppNotificationsProvider } from '@/components/autark-os/NotificationCenter';
import { cn } from '@/lib/utils';
import Sidebar, { MobileNavigation } from './Sidebar';
import SystemStatusHeader from './SystemStatusHeader';
import './shell.css';

const sidebarCollapsedStorageKey = 'autark-os.sidebarCollapsed';
const desktopQuery = '(min-width: 1024px)';
function subscribeDesktop(callback: () => void) {
  const media = window.matchMedia(desktopQuery);
  media.addEventListener('change', callback);
  return () => media.removeEventListener('change', callback);
}

function AppShell() {
  // Mount one header so Activity has one popover and keyboard focus owner.
  const desktop = useSyncExternalStore(subscribeDesktop, () => window.matchMedia(desktopQuery).matches, () => false);
  const [sidebarCollapsed, setSidebarCollapsed] = useState(() => localStorage.getItem(sidebarCollapsedStorageKey) === 'true');
  const [advanced, setAdvanced] = useState(() => localStorage.getItem('autark-os.advanced') === 'true');

  function toggleAdvanced() {
    setAdvanced(!advanced);
    localStorage.setItem('autark-os.advanced', String(!advanced));
  }

  function toggleSidebar() {
    setSidebarCollapsed(!sidebarCollapsed);
    localStorage.setItem(sidebarCollapsedStorageKey, String(!sidebarCollapsed));
  }

  const toggleLabel = sidebarCollapsed ? 'Expand sidebar' : 'Collapse sidebar';
  const navigation = { advanced, onToggle: toggleAdvanced };

  return (
    <AppNotificationsProvider>
      <div className={cn('grid min-h-dvh grid-cols-1 bg-app-page text-slate-50',
        desktop && (sidebarCollapsed ? 'grid-cols-[76px_minmax(0,1fr)]' : 'grid-cols-[210px_minmax(0,1fr)]'),
      )}>
        {desktop && (
          <aside className="sticky top-0 h-dvh border-r border-white/10">
            <Sidebar {...navigation} collapsed={sidebarCollapsed} />
          </aside>
        )}
        <div className="min-w-0">
          <div className="sticky top-0 z-40">
            <SystemStatusHeader desktop={desktop}>
              {desktop ? (
                <button aria-label={toggleLabel} className="shell-action" onClick={toggleSidebar} title={toggleLabel} type="button">
                  <PanelLeft />
                </button>
              ) : <MobileNavigation {...navigation} />}
            </SystemStatusHeader>
          </div>
          <div className="shell-pages p-4 md:p-5 2xl:px-6">
            <Outlet context={{ advanced }} />
          </div>
        </div>
      </div>
    </AppNotificationsProvider>
  );
}

export default AppShell;

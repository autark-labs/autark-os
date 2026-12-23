import { ApplianceNavigation } from './ApplianceNavigation';
import { Outlet } from 'react-router-dom';
import { useState, useSyncExternalStore } from 'react';
import { cn } from '@/lib/utils';
import MobileAppBar from './MobileAppBar';
import Sidebar from './Sidebar';
import SystemStatusHeader from './SystemStatusHeader';
import { AppNotificationsProvider } from '@/components/autark-os/NotificationCenter';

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
  const [sidebarCollapsed, setSidebarCollapsed] = useState(() => {
    if (typeof window === 'undefined') {
      return false;
    }
    return window.localStorage.getItem(sidebarCollapsedStorageKey) === 'true';
  });

  const [advanced, setAdvanced] = useState(() => localStorage.getItem('autark-os.advanced') === 'true');
  function toggleAdvanced() {
    setAdvanced(!advanced);
    localStorage.setItem('autark-os.advanced', String(!advanced));
  }
  const navigation = <ApplianceNavigation advanced={advanced} collapsed={desktop && sidebarCollapsed} onToggle={toggleAdvanced} />;

  function toggleSidebar() {
    setSidebarCollapsed((current) => {
      const next = !current;
      window.localStorage.setItem(sidebarCollapsedStorageKey, String(next));
      return next;
    });
  }

  return (
    <AppNotificationsProvider>
      <div className={cn(
        'grid min-h-screen grid-cols-1 grid-rows-[auto_auto_1fr] lg:grid-rows-1 bg-slate-950 text-slate-50 transition-[grid-template-columns] duration-300',
        sidebarCollapsed ? 'lg:grid-cols-[72px_minmax(0,1fr)]' : 'lg:grid-cols-[210px_minmax(0,1fr)]',
      )}>
        {desktop ? (
          <div><Sidebar collapsed={sidebarCollapsed} onToggleCollapse={toggleSidebar}>{navigation}</Sidebar></div>
        ) : (
          <><MobileAppBar />{navigation}</>
        )}
        <main className="min-w-0 bg-slate-800">
          <div className="sticky top-0 z-40 hidden lg:block">
            {desktop && <SystemStatusHeader advanced={advanced} />}
          </div>
          <div className="p-4 md:p-5 2xl:px-6">
            <Outlet context={{ advanced }} />
          </div>
        </main>
      </div>
    </AppNotificationsProvider>
  );
}

export default AppShell;

import { Activity, Archive, ChevronDown, Compass, Database, House, LayoutGrid, Settings2, ShieldCheck, Users, type LucideIcon } from 'lucide-react';
import { NavLink, useLocation } from 'react-router-dom';
import { cn } from '@/lib/utils';
import { preloadRoute } from '@/routePreload';
import { primaryNavigation, systemNavigation } from './navigationModel';

const navIcons: Record<string, LucideIcon> = {
  access: Users,
  activity: Activity,
  apps: LayoutGrid,
  backups: Archive,
  diagnostics: Activity,
  discover: Compass,
  home: House,
  pro: ShieldCheck,
  storage: Database,
};

export function ApplianceNavigation({ advanced, collapsed, onToggle }: {
  advanced: boolean;
  collapsed: boolean;
  onToggle: () => void;
}) {
  const { pathname } = useLocation();
  const itemClass = cn(
    'flex items-center justify-center gap-2 rounded-lg px-2 py-2 text-xs font-medium text-slate-300 hover:bg-slate-800 hover:text-white focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-cyan-300 lg:min-h-10 lg:text-sm',
    collapsed ? 'w-10' : 'lg:justify-start lg:gap-3 lg:px-3',
  );

  function renderLink(item: typeof primaryNavigation[number]) {
    const Icon = navIcons[item.icon];
    return (
      <NavLink
        key={item.id}
        aria-label={item.label}
        title={collapsed ? item.label : undefined}
        className={cn(itemClass, item.activePaths.includes(pathname) && 'bg-cyan-300 text-slate-950 hover:bg-cyan-200 hover:text-slate-950')}
        onFocus={() => preloadRoute(item.to)}
        onPointerEnter={() => preloadRoute(item.to)}
        to={item.to}
      >
        <Icon className="hidden size-4 lg:block" />
        {!collapsed && item.label}
      </NavLink>
    );
  }

  return (
    <nav aria-label="Primary navigation" className="flex flex-wrap justify-center gap-1 bg-slate-950 p-2 lg:grid lg:justify-normal lg:gap-2 lg:overflow-y-auto lg:p-0">
      {primaryNavigation.map(renderLink)}
      <button type="button" aria-label="Advanced" aria-expanded={advanced} title="Advanced" onClick={onToggle} className={cn(itemClass, 'lg:mt-3 lg:border-t lg:border-border')}>
        <Settings2 className="size-4" />
        {!collapsed && <>Advanced<ChevronDown className={cn('size-4 lg:ml-auto', advanced && 'rotate-180')} /></>}
      </button>
      {advanced && systemNavigation.map(renderLink)}
    </nav>
  );
}

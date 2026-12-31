import { Activity, Archive, ChevronDown, Compass, HardDrive, House, LayoutGrid, Network, ShieldCheck, Stethoscope, type LucideIcon } from 'lucide-react';
import { NavLink, useLocation } from 'react-router-dom';
import { cn } from '@/lib/utils';
import { preloadRoute } from '@/routePreload';
import { primaryNavigation, systemNavigation } from './navigationModel';

const navIcons: Record<string, LucideIcon> = {
  access: Network,
  activity: Activity,
  apps: LayoutGrid,
  backups: Archive,
  diagnostics: Stethoscope,
  discover: Compass,
  home: House,
  pro: ShieldCheck,
  storage: HardDrive,
};

export function ApplianceNavigation({ advanced, collapsed, onToggle, onNavigate }: {
  advanced: boolean;
  collapsed: boolean;
  onToggle: () => void;
  onNavigate?: () => void;
}) {
  const { pathname } = useLocation();
  const itemClass = cn(
    'flex min-h-11 w-full items-center gap-3 rounded-xl text-sm font-medium focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-cyan-300',
    collapsed ? 'justify-center' : 'px-3.5',
  );

  function renderLink(item: typeof primaryNavigation[number]) {
    const Icon = navIcons[item.icon];
    return (
      <NavLink
        key={item.id}
        aria-label={item.label}
        title={collapsed ? item.label : undefined}
        className={cn(itemClass, item.activePaths.includes(pathname)
          ? 'bg-cyan-300 text-slate-950'
          : 'text-slate-300 hover:bg-white/5 hover:text-white')}
        onFocus={() => preloadRoute(item.to)}
        onPointerEnter={() => preloadRoute(item.to)}
        onClick={onNavigate}
        to={item.to}
      >
        <Icon aria-hidden className="size-[18px]" />
        {!collapsed && item.label}
      </NavLink>
    );
  }

  return (
    <nav aria-label="Primary navigation" className="grid min-h-0 content-start gap-1 overflow-y-auto [scrollbar-width:thin]">
      {primaryNavigation.map(renderLink)}
      <button type="button" aria-label="Advanced" aria-expanded={advanced} title="Advanced" onClick={onToggle}
        className={cn(itemClass, 'mt-3 text-[11px] font-semibold tracking-widest text-slate-400 uppercase hover:bg-white/5 hover:text-white')}>
        {!collapsed && 'Advanced'}
        <ChevronDown aria-hidden className={cn('size-4', !collapsed && 'ml-auto', advanced && 'rotate-180')} />
      </button>
      {advanced && systemNavigation.map(renderLink)}
    </nav>
  );
}

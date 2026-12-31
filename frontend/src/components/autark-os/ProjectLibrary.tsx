import { Search } from 'lucide-react';
import type { ReactNode } from 'react';
import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';

export function LibraryHeader({
  title,
  search,
  onSearch,
  hideSearch = false,
  children,
}: {
  title: 'My Apps' | 'Discover' | 'Access';
  search: string;
  onSearch: (value: string) => void;
  hideSearch?: boolean;
  children: ReactNode;
}) {
  const installed = title === 'My Apps';
  return (
    <header className="flex flex-wrap items-center gap-3">
      <h1 className="mr-auto text-2xl font-bold tracking-tight sm:text-4xl">{title}</h1>
      {!hideSearch && (
        <label className="relative order-last w-full md:order-none md:w-1/3 md:max-w-88">
          <Search className="absolute left-3 top-3 size-4 text-slate-400" />
          <Input
            className="h-10 rounded-xl bg-slate-950/50 pl-10"
            type="search"
            placeholder={installed ? 'Find an installed app' : 'Search apps'}
            aria-label={installed ? 'Search my apps' : 'Search apps'}
            value={search}
            onChange={e => onSearch(e.target.value)}
          />
        </label>
      )}
      <div className="flex items-center gap-2">{children}</div>
    </header>
  );
}

export function LibraryFilters({
  filters,
  value,
  change,
}: {
  filters: string[];
  value: string;
  change: (value: string) => void;
}) {
  return (
    <div className="flex gap-2 overflow-x-auto py-1 [scrollbar-width:thin]" role="group" aria-label="Filter apps">
      {['', ...filters].map(option => (
        <button
          key={option}
          aria-pressed={value === option}
          className={cn(
            'shrink-0 cursor-pointer rounded-full px-3 py-2 text-xs sm:px-3.5 sm:text-[13px] font-medium focus-visible:outline-offset-[-3px]',
            option === value ? 'bg-sky-50 text-slate-900' : 'bg-slate-800 text-slate-200 hover:bg-slate-700',
          )}
          onClick={() => change(option)}
        >
          {option || 'All apps'}
        </button>
      ))}
    </div>
  );
}

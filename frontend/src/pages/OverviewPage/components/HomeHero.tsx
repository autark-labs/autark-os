import { ArrowRight } from 'lucide-react';
import { Link } from 'react-router-dom';
import { ContextChip } from '@/components/autark-os/ContextChip';
import { Button } from '@/components/ui/button';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import type { SystemSummary } from '@/types/system';
import { HomeScene } from '@/components/autark-os/HomeScene';
import './home.css';

type Props = {
  summary: SystemSummary | null;
  refreshError: string | null;
  onRefresh: () => void;
  refreshing: boolean;
  freeSpace?: string;
};

export function HomeHero({ summary, refreshError, onRefresh, refreshing, freeSpace }: Props) {
  const { installedProjects: apps, blockedRegistrations, freshness } = useApplicationStateRepository();
  const count = apps.filter(app => app.status === 'Running').length;
  const hasInventory = freshness.hasUsableData && freshness.phase !== 'stale';
  const blocked = blockedRegistrations.length;
  const needsReview = summary && (blocked > 0 || summary.issues.length > 0 || !summary.setup.complete);
  const status = refreshError
    ? summary
      ? 'Refresh paused'
      : 'Status unavailable'
    : !summary
      ? 'Checking'
      : needsReview
        ? 'Needs review'
        : 'System healthy';
  const empty = hasInventory && !apps.length && !blocked;
  const device = summary?.deviceName || 'Autark-OS';
  return (
    <header className="home-hero relative isolate overflow-hidden rounded-3xl bg-indigo-950 text-white">
      <HomeScene className="home-scene" />
      <div className="home-greeting p-5 md:p-8">
        <p className="max-w-full truncate text-xs font-semibold uppercase tracking-widest text-indigo-100" title={device}>
          {device}
        </p>
        <h1 className="my-2 text-3xl font-bold tracking-tighter sm:text-4xl xl:text-5xl">{timeGreeting()}.</h1>
        <p className="flex flex-wrap gap-x-2 text-sm text-indigo-50 sm:text-base">
          {!hasInventory
            ? freshness.phase === 'checking'
              ? 'Checking your apps…'
              : 'App status unavailable'
            : empty
              ? 'Choose your first app in Discover.'
              : blocked
                ? blocked + (blocked === 1 ? ' installation needs review' : ' installations need review')
                : count + ' of ' + apps.length + ' apps running'}
          {!empty && freeSpace && (
            <span>
              <span className="mr-2 hidden sm:inline">·</span>
              {freeSpace} free
            </span>
          )}
        </p>
        <div className="mt-5 flex flex-wrap items-center gap-3">
          <Button asChild className="rounded-full bg-white text-slate-900 hover:bg-sky-100">
            <Link to={empty ? '/discover' : '/apps'}>
              {empty ? 'Discover apps' : 'My Apps'}
              <ArrowRight />
            </Link>
          </Button>
          <ContextChip label={status} title="Home / Server status" tone={refreshError || needsReview ? 'warning' : 'muted'} busy={refreshing}>
            <p>{refreshError || summary?.setup.summary || status}</p>
            {refreshError && summary && <p>Showing the last known server status.</p>}
            {needsReview && (
              <Link className="underline" to="/diagnostics">
                Review server checks
              </Link>
            )}
            <Button disabled={refreshing} onClick={onRefresh} size="sm">
              Refresh Home
            </Button>
          </ContextChip>
        </div>
      </div>
    </header>
  );
}

function timeGreeting() {
  const hour = new Date().getHours();
  if (hour < 12) return 'Good morning';
  if (hour < 17) return 'Good afternoon';
  return 'Good evening';
}

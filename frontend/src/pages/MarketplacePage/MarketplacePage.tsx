import { useState } from 'react';
import { Boxes, ChevronDown, FileCode2, LoaderCircle, Plus } from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { apiErrorMessage } from '@/api/httpClient';
import { PageLoadingState } from '@/components/autark-os/PageLoadingState';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { LibraryFilters, LibraryHeader } from '@/components/autark-os/ProjectLibrary';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectDarkControlButton as Control } from '@/components/primitives/ProjectButtons';
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuTrigger } from '@/components/ui/dropdown-menu';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { ExtensionSlot } from '@/extensions/ExtensionSlot';
import { OPEN_ACTIVITY_EVENT } from '@/lib/actionNotifications';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useProjectCatalog } from '@/repositories/discoverRepository';
import { activeJobs, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import { downloadSize, type ProjectTemplate } from '@/types/compose';
import type { AutarkOsJob } from '@/types/jobs';
import { applicationDeepLinkForManagedApp } from '../ApplicationsPage/extensions/ApplicationsPage.deepLinks';
import { ComposeDialog } from './ComposeDialog';
import { Cinema, Vinyl } from './StoreArtwork';
import './storefront.css';

const collections = [
  { title: 'Everyday essentials', ids: ['homebox', 'actual-budget', 'syncthing', 'stirling-pdf', 'homepage', 'vaultwarden'] },
  { title: 'For your media library', ids: ['navidrome', 'kavita', 'jellyfin', 'audiobookshelf', 'komga', 'radarr'] },
  { title: 'Get organized', ids: ['memos', 'wallos', 'kanboard', 'grocy', 'mealie', 'flatnotes'] },
  { title: 'Build your homelab', ids: ['uptime-kuma', 'gogs', 'it-tools', 'redmine', 'mosquitto', 'gitea'] },
];
const featured = new Set(collections.flatMap(group => group.ids));

function openInstallActivity() {
  window.dispatchEvent(new CustomEvent(OPEN_ACTIVITY_EVENT, { detail: { tab: 'now' } }));
}

function installationTemplate(job: AutarkOsJob) {
  const step = job.steps[0]?.id;
  return step?.startsWith('compose:') ? step.slice('compose:'.length) : undefined;
}

function InstallationProgress({
  jobs,
  templates,
  paused,
}: {
  jobs: AutarkOsJob[];
  templates: ProjectTemplate[];
  paused: boolean;
}) {
  const active = jobs.find(job => job.status === 'running') ?? jobs.at(-1);
  if (!active) return null;
  const template = templates.find(t => t.id === installationTemplate(active));
  const name = template?.name ?? active.steps[0]?.label.replace(/^Install /, '') ?? 'app';
  return (
    <button className="install-progress" onClick={openInstallActivity} title="See installation activity">
      <ProjectIcon template={template} name={name} className="size-10" />
      <span className="grid min-w-0 flex-1 gap-2">
        <span className="flex items-center gap-2">
          {!paused && <LoaderCircle className="size-4 shrink-0 animate-spin text-cyan-700 motion-reduce:animate-none" />}
          <b role="status" className="truncate">
            {paused ? 'Progress unavailable' : active.status === 'queued' ? 'Queued' : 'Installing'} · {name}
          </b>
          {jobs.length > 1 && <span className="ml-auto shrink-0 text-xs text-cyan-800">+{jobs.length - 1} queued</span>}
        </span>
        {!paused && <span role="progressbar" aria-label={'Installation of ' + name} className="install-track" />}
      </span>
    </button>
  );
}

export default function MarketplacePage() {
  const catalog = useProjectCatalog();
  const inventory = useApplicationStateRepository();
  const jobs = useAutarkOsJobsQuery();
  const [params, setParams] = useSearchParams();
  const [search, setSearch] = useState('');
  const [category, setCategory] = useState('');
  const templates = catalog.data ?? [];
  const chosen = params.get('app') ?? params.get('detail');
  const template = templates.find(item => item.id === chosen);
  const source = params.get('source');
  const categories = [...new Set(templates.map(item => item.category))].sort();
  const query = search.trim().toLowerCase();
  const browsing = !query && !category;
  const matches = templates.filter(
    item =>
      (!category || item.category === category) &&
      [item.name, item.id, item.category, item.description].join(' ').toLowerCase().includes(query),
  );
  const projects = inventory.applicationState?.projects ?? [];
  const installed = new Map(projects.map(project => [project.template, project]));
  const found = new Set(inventory.applications.map(app => app.id));
  const queue = activeJobs(jobs.data, ['install_app']).filter(job => job.subjectId?.startsWith('project-'));
  const pending = new Map(queue.map(job => [installationTemplate(job), job]));
  const loading = catalog.isLoading || inventory.freshness.phase === 'checking';
  const close = () => setParams({}, { replace: true });

  function listing(item: ProjectTemplate, banner = false) {
    const app = installed.get(item.id);
    const conflict = found.has(item.id);
    const job = pending.get(item.id);
    const film = item.id === 'jellyfin';
    const size = downloadSize(item.downloadBytes);
    const label = job ? (job.status === 'queued' ? 'Queued' : 'Installing') : app ? 'Manage' : conflict ? 'Review' : 'Get';
    const content = (
      <>
        {banner && (
          <>
            {film ? <Cinema /> : <Vinyl />}
            <span className="feature-copy">
              <small>{film ? 'MOVIES & TV' : 'MUSIC'}</small>
              <strong>
                {film ? (
                  <>
                    Your own
                    <br />
                    home cinema
                  </>
                ) : (
                  <>
                    Your music,
                    <br />
                    on repeat
                  </>
                )}
              </strong>
            </span>
          </>
        )}
        <span className="flex w-full min-w-0 items-center gap-3">
          <ProjectIcon template={item} className={banner ? 'size-10' : 'size-12'} />
          <span className="min-w-0 flex-1">
            <b className="block text-[15px] font-semibold tracking-tight [overflow-wrap:anywhere]">{item.name}</b>
            <span className={'mt-0.5 line-clamp-2 text-[13px] leading-snug ' + (banner ? 'text-white' : 'text-slate-300')}>
              {conflict
                ? 'Found on this server'
                : banner
                  ? item.downloadBytes
                    ? '≈ ' + size + ' download'
                    : size
                  : item.description.split(/(?<=\.) /)[0]}
            </span>
          </span>
          <span className="flex shrink-0 flex-col items-center gap-1">
            <span className="store-pill">{label}</span>
            {!banner && (
              <small className="text-[11px] text-slate-400" title="Estimated download">
                {size}
              </small>
            )}
          </span>
        </span>
      </>
    );
    const style = banner ? 'store-feature ' + (film ? 'film' : 'vinyl') : 'store-row';
    if (job)
      return (
        <button key={item.id} className={style} onClick={openInstallActivity}>
          {content}
        </button>
      );
    if (app || conflict)
      return (
        <Link
          key={item.id}
          className={style}
          aria-label={label + ' ' + item.name}
          to={applicationDeepLinkForManagedApp(app?.id ?? item.id)}
        >
          {content}
        </Link>
      );
    return (
      <button
        key={item.id}
        className={style}
        disabled={!inventory.freshness.isCurrent}
        aria-label={'Set up ' + item.name}
        onClick={() => setParams({ app: item.id })}
      >
        {content}
      </button>
    );
  }

  function shelf(title: string, items: ProjectTemplate[]) {
    if (!items.length) return null;
    return (
      <section key={title}>
        <h2 className="mb-2 text-xl font-semibold tracking-tight">{title}</h2>
        <div className="store-grid">{items.map(item => listing(item))}</div>
      </section>
    );
  }

  const listings = new Map(templates.map(item => [item.id, item]));
  const byId = (ids: string[]) => ids.flatMap(id => listings.get(id) ?? []);
  return (
    <PageShell className="library-page" contentClassName="overflow-visible">
      <LibraryHeader title="Discover" search={search} onSearch={setSearch}>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Control size="lg">
              <Plus />
              Add your own
              <ChevronDown />
            </Control>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end">
            <DropdownMenuItem onSelect={() => setParams({ source: 'image' })}>
              <Boxes />
              Use an image
            </DropdownMenuItem>
            <DropdownMenuItem onSelect={() => setParams({ source: 'compose' })}>
              <FileCode2 />
              Paste Compose
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </LibraryHeader>
      <ExtensionSlot extensionId="autark-pro" surface="discover.insights" className="data-[extension-state=loading]:hidden" />
      <ExtensionActionTarget actionId="review-app" routeId="discover">
        <div className="flex min-w-0 flex-col gap-5">
          <LibraryFilters value={category} filters={categories} change={setCategory} />
          {loading && <PageLoadingState model={{ title: 'Loading apps', description: 'Reading the catalog.' }} />}
          {catalog.error && (
            <PageLoadError
              model={{ title: 'Catalog unavailable', message: apiErrorMessage(catalog.error), actionLabel: 'Retry' }}
              onRetry={() => void catalog.refetch()}
            />
          )}
          {!loading && (
            <ApplicationStateContent>
              {inventory.freshness.phase === 'stale' && (
                <p role="status">
                  Refresh app information before reviewing or starting an install.{' '}
                  <Control onClick={() => void inventory.refresh().catch(() => undefined)}>Refresh</Control>
                </p>
              )}
              {catalog.data && !matches.length && <p>No matching apps. Try another search or use an image.</p>}
              {browsing && (
                <>
                  <div className="store-features empty:hidden">
                    {byId(['jellyfin', 'navidrome']).map(item => listing(item, true))}
                  </div>
                  {collections.map(group => shelf(group.title, byId(group.ids)))}
                </>
              )}
              {shelf(
                browsing ? 'More to explore' : query ? 'Search results' : category,
                browsing ? matches.filter(t => !featured.has(t.id)) : matches,
              )}
              {chosen && catalog.data && !template && <p role="alert">That listing is unavailable.</p>}
              {template && !installed.has(template.id) && !found.has(template.id) && !pending.has(template.id) && (
                <ComposeDialog key={template.id} template={template} close={close} />
              )}
              {!chosen && (source === 'image' || source === 'compose') && (
                <ComposeDialog key={source} source={source} close={close} />
              )}
            </ApplicationStateContent>
          )}
          <InstallationProgress jobs={queue} templates={templates} paused={jobs.isError} />
        </div>
      </ExtensionActionTarget>
    </PageShell>
  );
}

import { useState } from 'react';
import { ArrowRight, Boxes, FileCode2, Search, Sparkles } from 'lucide-react';
import { Link, useSearchParams } from 'react-router-dom';
import { apiErrorMessage } from '@/api/httpClient';
import { PageLoadingState } from '@/components/autark-os/PageLoadingState';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { PageHeader } from '@/components/layout/PageHeader';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectDarkControlButton as Control, ProjectPrimaryButton as Primary } from '@/components/primitives/ProjectButtons';
import { ProjectPanel } from '@/components/primitives/Surface';
import { Input } from '@/components/ui/input';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { ExtensionSlot } from '@/extensions/ExtensionSlot';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useProjectCatalog } from '@/repositories/discoverRepository';
import { applicationDeepLinkForManagedApp } from '../ApplicationsPage/extensions/ApplicationsPage.deepLinks';
import { ComposeDialog } from './ComposeDialog';

export default function MarketplacePage() {
  const catalog = useProjectCatalog();
  const inventory = useApplicationStateRepository();
  const [params, setParams] = useSearchParams();
  const [opened, setOpened] = useState<string>();
  const [search, setSearch] = useState('');
  const [category, setCategory] = useState('');
  const templates = catalog.data ?? [];
  const chosen = params.get('app') ?? params.get('detail');
  const template = templates.find(item => item.id === chosen);
  const source = params.get('source');
  const categories = [...new Set(templates.map(item => item.category))].sort();
  const matches = templates.filter(item => (!category || item.category === category)
    && [item.name, item.id, item.category, item.description].join(' ').toLowerCase().includes(search.trim().toLowerCase()));
  const projects = inventory.applicationState?.projects ?? [];
  const installed = new Map(projects.map(project => [project.template, project]));
  const found = new Set(inventory.applications.map(app => app.id));

  const loading = catalog.isLoading || inventory.freshness.phase === 'checking';
  const grid = 'grid gap-4 sm:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-4';
  return <PageShell>
    <PageHeader title="Discover" icon={Sparkles} description="Choose an app or bring your own. Review every installation before it runs.">
      <Control onClick={() => setParams({ source: 'image' })}><Boxes />Use an image</Control>
      <Control onClick={() => setParams({ source: 'compose' })}><FileCode2 />Paste Compose</Control>
    </PageHeader>
    <ExtensionSlot extensionId="autark-pro" surface="discover.insights" className="data-[extension-state=loading]:hidden" />
    <ExtensionActionTarget actionId="review-app" routeId="discover">
      <div className="grid gap-4">
        <div className="flex flex-wrap items-center gap-3">
          <label className="relative min-w-0 flex-1 basis-64">
            <Search className="absolute left-3 top-3 size-4 text-muted-foreground" />
            <Input className="h-10 bg-background/50 pl-10" type="search" placeholder="Search apps" aria-label="Search apps" value={search} onChange={event => setSearch(event.target.value)} />
          </label>
          <select className="h-10 w-40 rounded-lg border border-input bg-popover px-3 text-sm" aria-label="Category" value={category} onChange={event => setCategory(event.target.value)}>
            <option value="">All categories</option>
            {categories.map(value => <option key={value}>{value}</option>)}
          </select>
          <span className="w-16 text-right text-sm tabular-nums text-muted-foreground" role="status">
            {catalog.data && (matches.length + (matches.length === 1 ? ' app' : ' apps'))}
          </span>
        </div>
        {loading && <PageLoadingState className={grid} model={{ title: 'Loading apps', description: 'Reading the catalog.' }}>
          {Array.from({ length: 12 }, (_, index) => <ProjectPanel key={index} className="grid min-h-56 gap-3" aria-hidden>
            <div className="flex items-center gap-3">
              <div className="size-12 rounded-xl bg-muted" /><div className="h-4 w-1/3 rounded bg-muted" />
            </div>
            <div className="h-3 rounded bg-muted" /><div className="h-3 w-3/4 rounded bg-muted" />
            <div className="ml-auto h-8 w-24 rounded-lg bg-muted" />
          </ProjectPanel>)}
        </PageLoadingState>}
        {catalog.error && <PageLoadError model={{ title: 'Catalog unavailable', message: apiErrorMessage(catalog.error), actionLabel: 'Retry' }} onRetry={() => void catalog.refetch()} />}
        {catalog.data && !matches.length && <p>No matching apps. Try another search or use an image.</p>}
        {!loading && <ApplicationStateContent>
          {inventory.freshness.phase === 'stale' && <p role="status">Refresh app information before reviewing or starting an install. <Control onClick={() => void inventory.refresh().catch(() => undefined)}>Refresh</Control></p>}
          <div className={grid}>
            {matches.map(item => {
              const app = installed.get(item.id);
              const conflict = found.has(item.id);
              return <ProjectPanel as="article" key={item.id} className="relative flex min-h-56 min-w-0 flex-col gap-3 transition-colors hover:border-primary/50">
                <div className="flex min-w-0 items-center gap-3">
                  <ProjectIcon template={item} />
                  <div className="min-w-0">
                    <h2 className="break-words text-base font-semibold">{item.name}</h2>
                    <p className="text-xs text-muted-foreground">{item.category}{item.source === 'Community' && ' · Community'}</p>
                  </div>
                </div>
                <p className="line-clamp-3 break-words text-sm leading-6 text-muted-foreground">{item.description}</p>
                <div className="mt-auto flex items-center justify-between gap-2 pt-1">
                  <span className="text-xs text-muted-foreground">{app ? 'Installed' : conflict ? 'Found on this server' : item.web ? 'Available' : 'No web interface'}</span>
                  {app || conflict
                    ? <Control asChild size="sm"><Link to={applicationDeepLinkForManagedApp(app?.id ?? item.id)}>{app ? 'Manage' : 'Review'}<ArrowRight /></Link></Control>
                    : <Primary size="sm" disabled={!inventory.freshness.isCurrent} aria-label={'Set up ' + item.name} className="after:absolute after:inset-0" onClick={() => { setOpened(item.id); setParams({ app: item.id }); }}>Set up<ArrowRight /></Primary>}
                </div>
              </ProjectPanel>;
            })}
          </div>
          {chosen && catalog.data && !template && <p role="alert">That listing is unavailable.</p>}
          {template && (opened === template.id || (!installed.has(template.id) && !found.has(template.id))) &&
            <ComposeDialog key={template.id} template={template} close={() => { setOpened(undefined); setParams({}, { replace: true }); }} />}
        </ApplicationStateContent>}
        {(source === 'image' || source === 'compose') &&
          <ComposeDialog key={source} source={source} close={() => setParams({}, { replace: true })} />}
      </div>
    </ExtensionActionTarget>
  </PageShell>;
}

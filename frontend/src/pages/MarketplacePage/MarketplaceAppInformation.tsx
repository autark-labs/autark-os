import { isRecipeSource } from '@/types/discover';
import { BookOpen, ChevronDown, ExternalLink, PackageOpen, TriangleAlert } from 'lucide-react';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { downloadSources, imagePublishers } from './extensions/MarketplacePage.logic';
import { cn } from '@/lib/utils';
import type { CatalogPolicy } from '@/types/discover';
import type { CatalogCheck, InstallPlan, MarketplaceApp } from '@/types/marketplace';

export function AppPermissions({ app, plan }: { app: MarketplaceApp; plan?: InstallPlan }) {
  const runtime = app.runtime;
  const services = runtime?.services?.length ? runtime.services : runtime ? [runtime] : [];
  const technical = plan?.technical;
  const ports = technical?.ports ?? services.flatMap(service => service.ports ?? []);
  const volumes = technical?.volumes ?? services.flatMap(service => service.volumes ?? []);
  const recipe = isRecipeSource(app.source);
  const storage = volumes.map(volume => {
    const [folder, target] = volume.split(':');
    return recipe && target ? folder + ' → ' + target : folder;
  });
  const dockerControl = volumes.some(volume => volume.split(':')[0].endsWith('/docker.sock'));
  const privileged = runtime?.privileged || services.some(service => service.privileged);
  const network = technical?.network || runtime?.network;
  return (
    <div className="grid gap-1 text-xs leading-5 text-muted-foreground">
      {dockerControl && <p className="text-app-status-warning-text">Can control Docker and change other apps on this server.</p>}
      {network === 'host' && <p className="text-app-status-warning-text">Shares the server’s network directly.</p>}
      {privileged && <p className="text-app-status-warning-text">Requests privileged access to the server.</p>}
      <details>
        <summary className="cursor-pointer font-medium text-foreground">Source and permissions</summary>
        <p>Source · {app.source || 'Unavailable'}</p>
        {downloadSources(app).map(source => <p className="break-all" key={source}>Download · {source}</p>)}
        {recipe && runtime?.image && <p className="break-all">Image · {runtime.image}</p>}
        {recipe && runtime?.environment?.length ? <p>Managed settings · {runtime.environment.join(', ')}</p> : null}
        <p>Privileged mode · {privileged ? 'Requested' : runtime?.privileged === false && services.every(service => service.privileged === false) ? 'Off' : 'Unknown'}</p>
        {!technical && <p>{runtime ? 'Catalog defaults. Installation settings can change these.' : 'Permission details unavailable.'}</p>}
        {network && <p>Network · {network}</p>}
        {[...new Set(ports)].map(port => <p key={port} className="break-all">Port · {port}</p>)}
        {[...new Set(storage)].map(path => <p key={path} className="break-all">Storage · {path}</p>)}
      </details>
    </div>
  );
}

function qualification(app: MarketplaceApp, policy?: CatalogPolicy) {
  if (!policy) return checkLabel(app.review?.lastQualification);
  return policy.checkedOn ? policy.hostArchitecture + ' · ' + policy.checkedOn : 'None recorded';
}

function CapabilityEvidence({ policy }: { policy: CatalogPolicy }) {
  return (
    <>
      <DetailLine label="Access" value={policy.capabilities.access} />
      <DetailLine label="Backup" value={policy.capabilities.backup} />
      <DetailLine label="Restore" value={policy.capabilities.restore} />
      <DetailLine label="Updates" value={policy.capabilities.updates} />
      <DetailLine label="Home integration" value={policy.homeIntegration} />
    </>
  );
}

export function CommunityHandoff({ app, policy }: { app: MarketplaceApp; policy?: CatalogPolicy }) {
  return (
    <div className="grid min-w-0 gap-1 text-xs leading-5 text-muted-foreground">
      {policy && <>
        <p className="break-all font-medium text-foreground">{policy.version} · {policy.hostArchitecture}</p>
        {!!policy.changes?.length && <div className="break-words text-app-status-warning-text">
          <p className="font-medium">Changes since the previous recipe</p>
          <ul className="grid gap-1">{policy.changes.map(change => <li key={change}>{change}</li>)}</ul>
        </div>}
        <dl className="grid gap-0.5 border-y border-border py-1">
          <CapabilityEvidence policy={policy} />
        </dl>
      </>}
      <p>Follow the <a className="text-app-accent underline" href={app.documentationUrl} rel="noreferrer" target="_blank">upstream setup guide</a> for app help.{' '}
        {app.source === 'Custom' ? 'You maintain this private recipe.' : 'Report definition issues to the Community catalog maintainers.'}</p>
      <a className="break-all text-app-accent underline" href={app.sourceUrl} rel="noreferrer" target="_blank">{app.sourceUrl}</a>
    </div>
  );
}

export function MarketplaceAppDetailsCard({ app, policy, className, compact = false }: { app: MarketplaceApp; policy?: CatalogPolicy; className?: string; compact?: boolean }) {
  return (
    <section className={cn('rounded-xl border border-sky-300/15 bg-slate-950/25 p-3', className)}>
      <div className="flex items-center justify-between gap-2">
        <div>
          <h4 className="text-sm font-semibold text-white">App details</h4>
        </div>
        <DocsSourceMenu app={app} />
      </div>

      <dl className={cn('grid gap-x-5 gap-y-2 text-xs', compact ? 'mt-3' : 'mt-3 sm:grid-cols-2')}>
        {app.maintainer && <DetailLine label="Maintainer" value={app.maintainer} />}
        {!!imagePublishers(app).length && <DetailLine label="Image publisher" value={imagePublishers(app).join(', ')} />}
        <DetailLine label="Startup tested" value={checkLabel(app.review?.startupCheck)} />
        <DetailLine label="Last qualification" value={qualification(app, policy)} />
        {policy && <>
          <DetailLine label="Catalog" value={policy.source === 'bundled' ? 'Bundled' : app.source} />
          <DetailLine label="Host architecture" value={policy.hostArchitecture} />
          <CapabilityEvidence policy={policy} />
        </>}
        {!compact && <>
          <DetailLine label="Type" value={serviceKindLabel(app.usage.kind)} />
          <DetailLine label="Data" value="Managed app storage" />
          <DetailLine label="Version" value={app.version || 'Unavailable'} />
          {app.size && <DetailLine label="Size" value={app.size} />}
          {app.lastUpdated && <DetailLine label="Last updated" value={app.lastUpdated} />}
          {app.downloads && <DetailLine label="Downloads" value={app.downloads} />}
        </>}
      </dl>

      <AppPermissions app={app} />
      {isRecipeSource(policy?.source) && <CommunityHandoff app={app} />}
      <p className="mt-3 text-xs leading-5 text-muted-foreground">{app.supportSummary}</p>

      <Collapsible className="mt-3 border-t border-sky-300/10 pt-3">
        <CollapsibleTrigger className="flex w-full cursor-pointer items-center justify-between gap-3 text-left text-xs font-semibold text-slate-300 hover:text-white">
          Advanced app info
          <ChevronDown className="size-4" />
        </CollapsibleTrigger>
        <CollapsibleContent>
          <div className="mt-3 grid gap-x-5 gap-y-3 rounded-lg bg-slate-900/45 p-3 text-xs leading-4 text-slate-300 sm:grid-cols-2">
            {app.technicalSummary && <p className="sm:col-span-2">{app.technicalSummary}</p>}
            {app.requirements.length > 0 && <InfoList label="Requirements" values={app.requirements} />}
            {app.includes.length > 0 && <InfoList label="Included services" values={app.includes} />}
            {app.usage.notes.length > 0 && <InfoList label="Good to know" values={app.usage.notes} />}
          </div>
        </CollapsibleContent>
      </Collapsible>
    </section>
  );
}

function checkLabel(check?: CatalogCheck | null) {
  return check ? `${check.architecture} · ${check.checkedOn}` : 'None recorded';
}

export function InstallCaution({ app, policy }: { app: MarketplaceApp; policy?: CatalogPolicy }) {
  return (
    <section className="rounded-lg border border-orange-400/40 bg-orange-500/10 p-4">
      <div className="flex items-start gap-3">
        <TriangleAlert className="mt-0.5 size-5 shrink-0 text-orange-200" />
        <div>
          <h4 className="font-bold text-slate-50">Review before installing</h4>
          <p className="mt-1 text-sm leading-6 text-slate-300">{app.supportSummary}</p>
          <p className="mt-2 text-xs leading-5 text-slate-400">Startup test · {checkLabel(app.review?.startupCheck)}. Last qualification · {qualification(app, policy)}.</p>
        </div>
      </div>
    </section>
  );
}

export function DocsSourceMenu({ app }: { app: MarketplaceApp }) {
  if (!app.sourceUrl && !app.documentationUrl) {
    return null;
  }

  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <button className="inline-flex h-8 shrink-0 items-center gap-1 rounded-lg border border-sky-300/20 bg-slate-900/60 px-2 text-xs font-medium text-slate-100 transition hover:border-cyan-300/60 hover:text-white" type="button">
          Docs + source
          <ChevronDown className="size-3.5" />
        </button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="w-60 border-sky-300/20 bg-app-overlay-panel text-slate-50 shadow-xl shadow-slate-950/20">
        <DropdownMenuLabel>{app.name}</DropdownMenuLabel>
        <DropdownMenuSeparator className="bg-sky-300/10" />
        {app.documentationUrl && (
          <DropdownMenuItem asChild className="focus:bg-slate-800 focus:text-white">
            <a href={app.documentationUrl} rel="noreferrer" target="_blank">
              <BookOpen className="mr-2 size-4" />
              Read docs
              <ExternalLink className="ml-auto size-3.5 text-slate-400" />
            </a>
          </DropdownMenuItem>
        )}
        {app.sourceUrl && (
          <DropdownMenuItem asChild className="focus:bg-slate-800 focus:text-white">
            <a href={app.sourceUrl} rel="noreferrer" target="_blank">
              <PackageOpen className="mr-2 size-4" />
              View source
              <ExternalLink className="ml-auto size-3.5 text-slate-400" />
            </a>
          </DropdownMenuItem>
        )}
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

function DetailLine({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex min-w-0 items-center justify-between gap-3 gap-y-1">
      <dt className="shrink-0 text-slate-400">{label}</dt>
      <dd className="min-w-0 break-words text-right font-medium text-slate-100" title={value}>{value}</dd>
    </div>
  );
}

function InfoList({ label, values }: { label: string; values: string[] }) {
  return (
    <div className="min-w-0">
      <p className="font-semibold text-slate-100">{label}</p>
      <ul className="mt-1 flex flex-wrap gap-x-3 gap-y-1">
        {values.map((value) => <li className="flex min-w-0 items-start gap-1.5" key={value}><span aria-hidden="true" className="mt-1.5 size-1 shrink-0 rounded-full bg-cyan-300" />{value}</li>)}
      </ul>
    </div>
  );
}

function serviceKindLabel(kind: string) {
  const labels: Record<string, string> = {
    'web-app': 'Web app',
    'companion-service': 'Companion service',
    'admin-service': 'Admin service',
    'background-service': 'Background service',
    infrastructure: 'Infrastructure',
  };
  return labels[kind] || kind.replaceAll('-', ' ');
}

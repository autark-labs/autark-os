import { useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { RefreshCw, ShieldCheck } from 'lucide-react';
import { ApplicationStateContent } from '@/components/autark-os/ApplicationStateNotice';
import { LibraryHeader } from '@/components/autark-os/ProjectLibrary';
import '@/components/autark-os/project-surface.css';
import { PageShell } from '@/components/layout/PageShell';
import {
  ProjectDarkControlButton as Control,
  ProjectPrimaryButton as Primary,
} from '@/components/primitives/ProjectButtons';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { ExtensionActionTarget } from '@/extensions/ExtensionActionTarget';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useAccessNetworkRepository } from '@/repositories/networkRepository';
import { applicationDeepLinkForManagedApp } from '../ApplicationsPage/extensions/ApplicationsPage.deepLinks';
import { NetworkAdvancedPanel } from './NetworkAdvancedPanel';
import { NetworkDevicesPanel } from './NetworkDevicesPanel';
import { NetworkIssuesPanel } from './NetworkIssuesPanel';
import { ReachabilityMatrix } from './ReachabilityMatrix';
import { AccessPageErrorState, AccessPageLoadingState, NetworkPanel } from './NetworkPage.shared';
import { buildDeviceViews, buildNetworkIssues } from './extensions/NetworkPage.logic';
import { accessDeepLinkForTab, parseAccessDeepLink, type AccessDeepLinkTab } from './extensions/NetworkPage.deepLinks';

export default function NetworkPage() {
  const location = useLocation();
  const navigate = useNavigate();
  const state = useApplicationStateRepository();
  const network = useAccessNetworkRepository();
  const [query, search] = useState('');
  const { tab, id } = parseAccessDeepLink(location.search);
  const projects = state.applicationState?.projects ?? [];
  const services = state.applications.filter(
    app => app.evidence && !['managed', 'available'].includes(app.relationship),
  );
  const other = projects.filter(app => !app.port);
  const matches = projects.filter(app => app.port && app.name.toLowerCase().includes(query.trim().toLowerCase()));
  const stale = state.freshness.phase === 'stale';
  const issuesStale = Boolean(network.diagnosticsError || network.reconciliationError);
  const issuesUnavailable =
    (network.diagnosticsError && !network.diagnostics) || (network.reconciliationError && !network.reconciliation);
  const issues = buildNetworkIssues(network.diagnostics, network.reconciliation);
  for (const app of projects) {
    if (app.accessIssue)
      issues.push({
        label: app.name,
        id: 'access-' + app.id,
        appId: app.id,
        status: 'warning',
        source: 'app',
        message: app.accessIssue,
        detail: '',
        actionLabel: null,
      });
  }
  const ts = network.tailscale;
  const ready = ts?.connected && ts.magicDnsReady && ts.httpsReady;
  const refreshing = network.isFetching || state.isFetching;
  const refresh = () => void Promise.all([network.refresh(), state.refresh()]).catch(() => undefined);
  const select = (next: string) => {
    search('');
    navigate(accessDeepLinkForTab(next as AccessDeepLinkTab), { replace: true });
  };

  return (
    <PageShell className="library-page">
      <ExtensionActionTarget actionId="review-access" routeId="access">
        <LibraryHeader title="Access" search={query} onSearch={search} hideSearch={tab !== 'matrix'}>
          {tab !== 'advanced' &&
            (ready ? (
              <Control size="sm" onClick={() => select('advanced')}>
                <ShieldCheck />
                Tailscale <span className="text-emerald-300">Connected</span>
              </Control>
            ) : (
              <Primary size="sm" onClick={() => select('advanced')}>
                {ts?.connected
                  ? 'Finish Tailscale setup'
                  : ts?.state === 'needs_approval'
                    ? 'Review approval'
                    : ts
                      ? 'Enable private access'
                      : 'Check Tailscale'}
              </Primary>
            ))}
          <Control aria-label="Refresh" title="Refresh" size="icon" onClick={refresh} disabled={refreshing}>
            <RefreshCw className={refreshing ? 'animate-spin motion-reduce:animate-none' : ''} />
          </Control>
        </LibraryHeader>
      </ExtensionActionTarget>
      <Tabs value={tab} onValueChange={select} className="gap-5">
        <TabsList className="library-tabs" aria-label="Access sections">
          <TabsTrigger value="matrix">Apps</TabsTrigger>
          {(other.length + services.length > 0 || tab === 'other') && (
            <TabsTrigger value="other">Other services</TabsTrigger>
          )}
          {(issues.length > 0 || issuesStale || tab === 'issues') && (
            <TabsTrigger value="issues">Issues{issues.length ? ' · ' + issues.length : ''}</TabsTrigger>
          )}
          <TabsTrigger value="devices">Devices</TabsTrigger>
          <TabsTrigger value="advanced">Tailscale setup</TabsTrigger>
        </TabsList>
        <TabsContent value="matrix" className="space-y-4">
          <ApplicationStateContent>
            {stale && (
              <p role="alert" className="text-amber-200">
                App status is out of date. Refresh before changing access.
              </p>
            )}
            {!!network.error && (
              <p role="alert" className="text-amber-200">
                Some network checks are unavailable. Refresh to try again.
              </p>
            )}
            {matches.length ? (
              <ReachabilityMatrix key={id} projects={matches} stale={stale} focus={id} />
            ) : (
              <div className="library-panel space-y-3 p-6 text-center">
                {query ? (
                  <>
                    <p>No matching apps.</p>
                    <Control onClick={() => search('')}>Clear search</Control>
                  </>
                ) : (
                  <>
                    <p>No apps with web access yet.</p>
                    <Primary asChild>
                      <Link to="/discover">Browse Discover</Link>
                    </Primary>
                  </>
                )}
              </div>
            )}
          </ApplicationStateContent>
        </TabsContent>
        <TabsContent value="other">
          <ApplicationStateContent>
            <NetworkPanel
              title="Other services"
              description="Apps without a web page and services outside Autark’s control."
            >
              {other.map(app => (
                <div key={app.id} className="text-sm">
                  <b>{app.name}</b> · {app.status} · No web page
                  <p>{app.internalPorts?.join(', ')}</p>
                  <Link className="text-cyan-200 underline" to={applicationDeepLinkForManagedApp(app.id)}>
                    Manage app
                  </Link>
                </div>
              ))}
              {services.map(app => (
                <div key={app.id} className="text-sm">
                  <b>{app.name}</b> · {app.relationshipLabel}
                  <p>{app.evidence?.summary}</p>
                  <p className="break-all">{app.evidence?.url}</p>
                </div>
              ))}
              {!services.length && !other.length && <p>No other services found.</p>}
            </NetworkPanel>
          </ApplicationStateContent>
        </TabsContent>
        <TabsContent value="issues">
          {!!issuesUnavailable && (
            <AccessPageErrorState
              title="Issue checks unavailable"
              message="Some checks could not run."
              onRetry={refresh}
            />
          )}
          {(!issuesUnavailable || issues.length > 0) && (
            <NetworkIssuesPanel
              stale={issuesStale}
              issues={issues}
              onReviewServices={appId => {
                const waiting = network.reconciliation?.apps.some(
                  link => link.appId === appId && link.status === 'waiting',
                );
                if (appId && !waiting && projects.some(app => app.id === appId))
                  navigate(applicationDeepLinkForManagedApp(appId, { panel: 'manage' }));
                else select(appId ? 'advanced' : 'matrix');
              }}
            />
          )}
        </TabsContent>
        <TabsContent value="devices">
          {network.devicesError && !network.hasDeviceData ? (
            <AccessPageErrorState
              title="Device list unavailable"
              message="Tailscale devices could not be read."
              onRetry={refresh}
            />
          ) : (
            <NetworkDevicesPanel devices={buildDeviceViews(ts, network.tailnetDevices)} />
          )}
        </TabsContent>
        <TabsContent value="advanced" className="space-y-4">
          {ts ? (
            <NetworkAdvancedPanel tailscale={ts} />
          ) : network.isLoading ? (
            <AccessPageLoadingState label="Checking Tailscale" sublabel="Reading this server’s connection status." />
          ) : (
            <AccessPageErrorState
              title="Tailscale status unavailable"
              message="Refresh to try again."
              onRetry={refresh}
            />
          )}
          <Link to="/diagnostics" className="inline-block text-sm text-cyan-200 underline">
            View connection checks in Diagnostics
          </Link>
        </TabsContent>
      </Tabs>
    </PageShell>
  );
}

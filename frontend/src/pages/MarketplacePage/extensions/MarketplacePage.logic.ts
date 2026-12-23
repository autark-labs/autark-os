import betaScope from '@beta-scope';
import { applicationRouteWithManagementPanel } from '../../ApplicationsPage/extensions/ApplicationsPage.deepLinks';
import type { DiscoverAppView } from '@/types/discover';
import type { MarketplaceApp } from '@/types/marketplace';
import type { MarketplaceStatusFilter } from './MarketplacePage.constants';

/**
 * @param {{ apps?: unknown[]; hideInstalled?: boolean; installedAppIds?: Set<string>; searchQuery?: string; selectedCategory?: string; sortBy?: string }} params
 */
type MarketplaceVisibleAppsParams = {
  apps?: MarketplaceApp[];
  hideInstalled?: boolean;
  installedAppIds?: Set<string>;
  searchQuery?: string;
  selectedCategory?: string;
  sortBy?: string;
};

type MarketplaceVisibleAppViewsParams = {
  views?: DiscoverAppView[];
  hideInstalled?: boolean;
  searchQuery?: string;
  selectedCategory?: string;
  sortBy?: string;
  statusFilter?: MarketplaceStatusFilter;
};


/**
 * Keep first-run suggestions small; eligibility and starter selection share
 * the release-owned scope record with backend onboarding.
 */
export const betaStarterAppIds = betaScope.apps.filter((app) => app.starter).map((app) => app.id);
export const defaultDiscoverAppId = betaStarterAppIds[0] ?? null;

export function marketplaceVisibleApps({
  apps = [],
  hideInstalled = false,
  installedAppIds = new Set(),
  searchQuery = '',
  selectedCategory = 'All',
  sortBy = 'Recommended',
}: MarketplaceVisibleAppsParams = {}) {
  return sortMarketplaceApps(
    apps.filter((app) => (selectedCategory === 'All' || app.category === selectedCategory) && (!hideInstalled || !installedAppIds.has(app.id)) && marketplaceAppMatchesSearch(app, searchQuery)),
    sortBy,
  );
}

/**
 * @param {{ views?: Array<{ app: unknown; state?: string }>; hideInstalled?: boolean; searchQuery?: string; selectedCategory?: string; sortBy?: string }} params
 */
export function marketplaceVisibleAppViews({
  views = [],
  hideInstalled = false,
  searchQuery = '',
  selectedCategory = 'All',
  sortBy = 'Recommended',
  statusFilter = 'all',
}: MarketplaceVisibleAppViewsParams = {}) {
  const appOrder = new Map(marketplaceVisibleApps({
    apps: views.map((view) => view.app),
    hideInstalled: false,
    searchQuery,
    selectedCategory,
    sortBy,
  }).map((app, index) => [app.id, index]));

  return views
    .filter((view) => appOrder.has(view.app.id))
    .filter((view) => !hideInstalled || view.application.relationship !== 'managed')
    .filter((view) => marketplaceStatusMatches(view, statusFilter))
    .sort((left, right) => (appOrder.get(left.app.id) ?? 0) - (appOrder.get(right.app.id) ?? 0));
}

export function marketplaceStatusMatches(view: Pick<DiscoverAppView, 'application'>, statusFilter: MarketplaceStatusFilter) {
  if (statusFilter === 'installed') {
    return view.application.relationship === 'managed';
  }
  if (statusFilter === 'available') {
    return view.application.relationship === 'available';
  }
  return true;
}

export function marketplacePrimaryRoute(view: Pick<DiscoverAppView, 'application'> | null | undefined = null) {
  const action = view?.application.primaryAction;
  if (!action || action.disabled || action.kind !== 'route' || !action.href) {
    return null;
  }
  if (action.id === 'manage') {
    return applicationRouteWithManagementPanel(action.href) ?? null;
  }
  if (action.id === 'review_existing' || action.id === 'recover') {
    return action.href;
  }
  return null;
}

export function starterCatalogForDiscover(apps: MarketplaceApp[]) {
  const byId = new Map(apps.map((app) => [app.id, app]));
  return betaStarterAppIds.map((appId) => byId.get(appId)).filter((app): app is MarketplaceApp => Boolean(app));
}

// Source repositories and the registries delivering the images can differ.
export function downloadSources(app: MarketplaceApp) {
  const runtime = app.runtime;
  const images = runtime?.services?.length ? runtime.services.map(service => service.image) : [runtime?.image];
  const sources = new Set<string>();
  for (const image of images) {
    if (!image) continue;
    const host = image.split('/')[0];
    const registry = image.includes('/') && (host.includes('.') || host.includes(':') || host === 'localhost') ? host : 'docker.io';
    sources.add(registry === 'docker.io' ? 'Docker Hub' : registry);
  }
  return [...sources];
}

export function marketplaceAppMatchesSearch(app: MarketplaceApp, searchQuery: string) {
  const query = searchQuery.trim().toLowerCase();
  if (!query) {
    return true;
  }
  const text = [
    app.id,
    app.name,
    app.category,
    app.description,
    app.shortValue,
    app.plainLanguage,
    app.usage.kind,
    app.usage.headline,
    app.usage.summary,
    ...app.tags,
    ...app.bestFor,
    ...app.highlights,
  ].join(' ').toLowerCase();
  // A goal such as “sync files” can span the description and the usage guide.
  return query.split(/\s+/).every(word => text.includes(word)
    || (word.length > 3 && word.endsWith('s') && text.includes(word.slice(0, -1))));
}

export function sortMarketplaceApps(apps: MarketplaceApp[], sortBy: string) {
  const sorted = [...apps];
  switch (sortBy) {
    case 'Easiest to install':
      return sorted.sort((left, right) => marketplaceDifficultyRank(left.difficulty) - marketplaceDifficultyRank(right.difficulty) || left.name.localeCompare(right.name));
    case 'Recently updated':
      return sorted.sort((left, right) => marketplaceUpdateRank(left.lastUpdated) - marketplaceUpdateRank(right.lastUpdated) || left.name.localeCompare(right.name));
    default:
      return sorted.sort((left, right) => Number(right.access.privateAccessRecommended) - Number(left.access.privateAccessRecommended) || left.name.localeCompare(right.name));
  }
}

export function marketplaceDifficultyRank(difficulty: string) {
  const normalized = difficulty.toLowerCase();
  if (normalized.includes('easy')) return 0;
  if (normalized.includes('moderate')) return 1;
  return 2;
}


export function marketplaceUpdateRank(lastUpdated: string) {
  const value = lastUpdated.toLowerCase();
  if (value.includes('today') || value.includes('recent')) return 0;
  if (value.includes('day')) return 1;
  if (value.includes('week')) return 2;
  if (value.includes('month')) return 3;
  return 4;
}

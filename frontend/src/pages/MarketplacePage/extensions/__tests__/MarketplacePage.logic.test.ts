import assert from 'node:assert/strict';
import { test } from 'vitest';
import betaScope from '@beta-scope';
import {
  betaStarterAppIds,
  marketplacePrimaryRoute,
  marketplaceVisibleAppViews,
  marketplaceVisibleApps,
  starterCatalogForDiscover,
} from '../MarketplacePage.logic';
import { buildApplicationSurfaceItems } from '../../../ApplicationsPage/extensions/ApplicationsPage.liveModel';

function app(overrides = {}) {
  return {
    access: { privateAccessRecommended: false },
    badge: 'Community',
    bestFor: ['families'],
    category: 'Media',
    description: 'Stream movies at home',
    difficulty: 'Easy',
    downloads: '2.1k',
    highlights: ['Fast setup'],
    id: 'jellyfin',
    installTime: '2-3 minutes',
    lastUpdated: 'today',
    name: 'Jellyfin',
    plainLanguage: 'A home media server',
    shortValue: 'Media streaming',
    tags: ['video'],
    usage: { kind: 'Media' },
    ...overrides,
  };
}

test('marketplaceVisibleApps filters by category, installed state, and search query', () => {
  const apps = [
    app({ id: 'jellyfin', name: 'Jellyfin', category: 'Media', badge: 'Official' }),
    app({ id: 'vaultwarden', name: 'Vaultwarden', category: 'Security', description: 'Password manager' }),
    app({ id: 'homepage', name: 'Homepage', category: 'Utilities', tags: ['dashboard'] }),
  ];
  const visible = marketplaceVisibleApps({
    apps,
    hideInstalled: true,
    installedAppIds: new Set(['jellyfin']),
    searchQuery: 'password',
    selectedCategory: 'Security',
    sortBy: 'Recommended',
  });

  assert.deepEqual(visible.map((item) => item.id), ['vaultwarden']);
});

test('marketplaceVisibleAppViews hides only canonical current-instance installs', () => {
  const views = [
    discoverView('vaultwarden', 'managed', { category: 'Security' }),
    discoverView('jellyfin', 'blocked', { name: 'Jellyfin', category: 'Media' }),
    discoverView('homepage', 'blocked', { name: 'Homepage', category: 'Utilities' }),
  ];

  const visible = marketplaceVisibleAppViews({
    views,
    hideInstalled: true,
    selectedCategory: 'All',
    sortBy: 'Recommended',
  });

  assert.deepEqual(visible.map((view) => view.application.id), ['homepage', 'jellyfin']);
});

test('marketplaceVisibleAppViews filters canonical availability and installs', () => {
  const views = [
    discoverView('available', 'available'),
    discoverView('installed', 'managed'),
    discoverView('found', 'blocked'),
  ];

  assert.deepEqual(marketplaceVisibleAppViews({ views, statusFilter: 'available' }).map((view) => view.application.id), ['available']);
  assert.deepEqual(marketplaceVisibleAppViews({ views, statusFilter: 'installed' }).map((view) => view.application.id), ['installed']);
});

test('marketplacePrimaryRoute follows My Apps management and existing-service actions', () => {
  for (const disabled of [false, true]) {
    assert.equal(marketplacePrimaryRoute({
      application: application('homepage', 'recovery_required', { id: 'recover', kind: 'route', href: '/apps?review=homepage', disabled }),
    }), disabled ? null : '/apps?review=homepage');
  }
  assert.equal(marketplacePrimaryRoute({
    application: application('vaultwarden', 'managed', { id: 'manage', kind: 'route', href: '/apps?focus=managed%3Avaultwarden', disabled: false }),
  }), '/apps?focus=managed%3Avaultwarden&panel=manage');
  assert.equal(marketplacePrimaryRoute({
    application: application('vaultwarden', 'blocked', { id: 'review_existing', kind: 'route', href: '/apps?review=vaultwarden', disabled: false }),
  }), '/apps?review=vaultwarden');
  assert.equal(marketplacePrimaryRoute({
    application: application('vaultwarden', 'available', { id: 'review_setup', kind: 'route', href: '/discover?app=vaultwarden', disabled: false }),
  }), null);
  assert.equal(marketplacePrimaryRoute({
    application: application('vaultwarden', 'managed', { id: 'manage', kind: 'route', href: '/apps?focus=managed%3Avaultwarden', disabled: true }),
  }), null);
});

test('Discover and My Apps consume the same canonical relationship', () => {
  const canonical = application('vaultwarden', 'managed');
  canonical.runtime = {
    appId: 'vaultwarden', appName: 'Vaultwarden', category: 'Security', description: '', image: '', friendlyStatus: 'Ready',
    technicalStatus: 'running', readinessState: 'ready', attentionState: 'none', availableActions: [], recentEvents: [], appConfiguration: [],
  };
  const discover = discoverView('vaultwarden', 'available');
  discover.application = canonical;

  assert.deepEqual(marketplaceVisibleAppViews({ views: [discover], statusFilter: 'installed' }).map((view) => view.application.id), ['vaultwarden']);
  assert.deepEqual(buildApplicationSurfaceItems({ applications: [canonical] }).map((item) => item.id), ['vaultwarden']);

  canonical.relationship = 'blocked';
  assert.deepEqual(marketplaceVisibleAppViews({ views: [discover], statusFilter: 'installed' }), []);
  assert.deepEqual(buildApplicationSurfaceItems({ applications: [canonical] }), []);
});

function discoverView(id, relationship, appOverrides = {}) {
  return { application: application(id, relationship), app: app({ id, name: id, ...appOverrides }), serviceKindLabel: 'App', estimatedInstallTime: '2 minutes', difficulty: 'Easy', setupSchema: { appId: id, version: 1, inputs: [] } };
}

function application(id, relationship, primaryAction = { id: 'review_setup', kind: 'route', href: `/discover?app=${id}`, disabled: false }) {
  return {
    id, name: id, category: 'Apps', image: '', summary: '', description: '', relationship, catalogAvailability: 'installable', appInstanceId: relationship === 'managed' ? id : '',
    runtimeState: relationship === 'managed' ? 'running' : 'unknown', ownershipState: relationship === 'managed' ? 'owned' : 'unowned', accessState: 'not_ready', backupState: 'backup_disabled', issues: [],
    relationshipLabel: relationship, relationshipDescription: '', statusTone: 'neutral', cardTone: 'neutral',
    primaryAction: { label: 'Action', method: null, reason: '', ...primaryAction }, availableActions: [], runtime: null, evidence: null,
  };
}

test('marketplaceVisibleApps applies supported sort modes', () => {
  const apps = [
    app({ id: 'advanced', name: 'Advanced App', difficulty: 'Advanced', downloads: '3m', lastUpdated: '1 month ago' }),
    app({ id: 'easy', name: 'Easy App', difficulty: 'Easy', downloads: '10k', lastUpdated: 'today' }),
    app({ id: 'moderate', name: 'Moderate App', difficulty: 'Moderate', downloads: '50k', lastUpdated: '1 week ago' }),
  ];

  assert.deepEqual(marketplaceVisibleApps({ apps, sortBy: 'Easiest to install' }).map((item) => item.id), ['easy', 'moderate', 'advanced']);
  assert.deepEqual(marketplaceVisibleApps({ apps, sortBy: 'Recently updated' }).map((item) => item.id), ['easy', 'moderate', 'advanced']);
});

test('expanded catalog keeps onboarding and the starter filter limited to three apps', () => {
  assert.equal(betaScope.apps.length, 35);
  assert.deepEqual(betaStarterAppIds, ['freshrss', 'homepage', 'syncthing']);
  const catalog = betaScope.apps.map(({ id, label }) => app({ id, name: label, supportLevel: 'Needs testing' }));
  assert.equal(marketplaceVisibleApps({ apps: catalog }).length, 35);
  assert.deepEqual(starterCatalogForDiscover(catalog).map((item) => item.id), betaStarterAppIds);
});

test('starterCatalogForDiscover keeps the basic catalog focused on selected starter apps', () => {
  const apps = [
    app({ id: 'advanced', name: 'Advanced App', difficulty: 'Advanced', supportLevel: 'Advanced' }),
    app({ id: 'homepage', name: 'Homepage', category: 'Utilities', supportLevel: 'Ready' }),
    app({ id: 'freshrss', name: 'FreshRSS', category: 'Productivity', supportLevel: 'Ready' }),
    app({ id: 'syncthing', name: 'Syncthing', category: 'Productivity', supportLevel: 'Ready' }),
    app({ id: 'vaultwarden', name: 'Vaultwarden', category: 'Security', supportLevel: 'Ready' }),
    app({ id: 'easy-ready', name: 'Easy Ready', supportLevel: 'Ready' }),
  ];

  assert.deepEqual(starterCatalogForDiscover(apps).map((item) => item.id), betaStarterAppIds);
});

test('activity searches can span fields, tolerate plurals and still require every word', () => {
  const apps = [
    app({ id: 'syncthing', name: 'Syncthing', shortValue: 'Private file sync' }),
    app({ id: 'freshrss', name: 'FreshRSS', shortValue: 'Follow the news', usage: { headline: 'Read your own feeds' } }),
  ];
  const search = searchQuery => marketplaceVisibleApps({ apps, searchQuery }).map(item => item.id);
  assert.deepEqual(search('SYNC files'), ['syncthing']);
  assert.deepEqual(search('read   news'), ['freshrss']);
  assert.deepEqual(search('FreshRSS'), ['freshrss']);
  assert.deepEqual(search('sync news'), []);
});

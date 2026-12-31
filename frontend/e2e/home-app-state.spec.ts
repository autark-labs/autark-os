import { expect, test, type Locator } from 'playwright/test';
import type { DiscoverAppView } from '../src/types/discover';
import type { ApplicationState } from '../src/types/applicationState';
import { expectNoHorizontalOverflow, installMockApi } from './support/mockApi';

test('Home does not fetch an unused activity feed and shares recommendations with Activity', async ({ page }) => {
  await installMockApi(page, 'idle');
  const activityRequests: string[] = [];
  await page.route('**/api/activity*', (route) => {
    activityRequests.push(route.request().url());
    return route.fulfill({ status: 503, json: { message: 'Activity offline' } });
  });
  await page.goto('/home');
  await expect(page.getByRole('region', { name: 'Your Apps' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Home activity' })).toContainText('Review unused data');
  await page.getByRole('button', { name: 'Open activity: Needs review', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Action needed' })).toContainText('Review unused data');
  expect(activityRequests).toEqual([]);
  await expect(page.getByText('Some live Home information is unavailable:')).toBeHidden();
  await page.getByRole('button', { name: 'Review storage', exact: true }).click();
  await expect(page).toHaveURL(/\/storage$/);
});

test('Home still explains an unavailable system summary on mobile', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await installMockApi(page, 'idle');
  await page.route('**/api/system-summary', (route) => route.fulfill({ status: 503, json: { message: 'Summary offline' } }));
  await page.goto('/home');
  await page.getByRole('button', { name: 'Status unavailable', exact: true }).click();
  await expect(page.getByText('Summary offline', { exact: true })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('region', { name: 'Your Apps' })).toBeVisible();
});

test('failed recommendations stay honest in notifications and can be retried', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await installMockApi(page, 'idle');
  let offline = true;
  let failedRequests = 0;
  await page.route('**/api/recommended-action', (route) => {
    if (!offline) return route.fallback();
    failedRequests++;
    return route.fulfill({ status: 503, json: { message: 'Recommendations offline' } });
  });
  await page.goto('/home');
  await expect.poll(() => failedRequests).toBeGreaterThanOrEqual(2);
  await page.getByRole('button', { name: 'Open activity: Status unavailable', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Current activity is unavailable');
  await expect(page.getByText('Nothing needs your attention.', { exact: true })).toBeHidden();
  await expect(page.getByText('Some live Home information is unavailable:')).toBeHidden();
  await expectNoHorizontalOverflow(page);
  offline = false;
  await page.getByRole('button', { name: 'Retry status', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Action needed' })).toContainText('Review unused data');
  await expect(page.getByText('Current activity is unavailable')).toBeHidden();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: 'Open activity: Needs review', exact: true })).toBeFocused();
});

test('notifications wait for recommendations before reporting an empty result', async ({ page }) => {
  await installMockApi(page, 'idle');
  let finishResponse: () => Promise<void>;
  await page.route('**/api/recommended-action', (route) => {
    finishResponse = () => route.fulfill({ json: { id: 'no-action-needed' } });
  });
  await page.goto('/home');
  await page.getByRole('button', { name: 'Open activity: Checking', exact: true }).click();
  await expect(page.getByText('Checking activity…', { exact: true })).toBeVisible();
  await expect(page.getByText('Nothing needs your attention.', { exact: true })).toBeHidden();
  await finishResponse!();
  await expect(page.getByText('Nothing needs your attention.', { exact: true })).toBeVisible();
});

test('Home and My Apps keep the same managed app visible across runtime states', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  const application = snapshot.applications.find((app) => app.relationship === 'managed');
  if (!application?.runtime) throw new Error('Expected a managed runtime fixture');
  snapshot.applications = [application];
  await page.route('**/api/application-state*', (route) => route.fulfill({ json: snapshot }));

  for (const [state, label] of [
    ['starting', 'Starting'], ['degraded', 'Needs attention'], ['stopped', 'Stopped'], ['ready', 'Running'],
  ] as const) {
    application.runtime.state = state;
    application.availableActions = state === 'ready'
      ? [{ id: 'open', label: 'Open', kind: 'external', href: application.runtime.accessUrl, method: null, disabled: false, reason: '' }]
      : [];
    await page.goto('/apps');
    await expect(page.getByText(application.name, { exact: true }).first()).toBeVisible();
    await page.locator('a[href="/home"]').first().click();
    const launcher = page.getByRole('region', { name: 'Your Apps' });
    await expect(launcher.getByText(application.name, { exact: true })).toBeVisible();
    await expect(launcher.getByText(label, { exact: true })).toBeVisible();
    await expect(page.getByText('No apps installed yet', { exact: true })).toBeHidden();
    if (state === 'ready') {
      await expect(launcher.getByRole('link', { name: `Open ${application.name}`, exact: true }).first()).toHaveAttribute('href', application.runtime.accessUrl!);
    } else {
      await expect(launcher.getByRole('link', { name: `Open ${application.name}`, exact: true })).toHaveCount(0);
      const manage = launcher.getByRole('link', { name: `Manage ${application.name}`, exact: true }).first();
      await expect(manage).toHaveAttribute('href', '/apps?focus=managed%3Avaultwarden&panel=manage');
      await manage.click();
      await expect(page.getByRole('tab', { name: 'Guide', exact: true })).toBeVisible();
    }
  }

  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole('region', { name: 'Your Apps' }).getByText(application.name, { exact: true })).toBeVisible();
});

test('canonical Open agrees across Home, app grid/list/management/guide/links, Access and Discover', async ({ page }) => {
  test.setTimeout(60_000);
  await page.setViewportSize({ width: 1440, height: 960 });
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  const app = snapshot.applications.find((item) => item.relationship === 'managed')!;
  const discover = await page.evaluate(async () => (await fetch('/api/discover/apps')).json());
  app.name = app.runtime!.appName = 'Vaultwarden';
  app.runtime!.accessUrl = 'http://raw.example:8080';
  discover.find((view) => view.application.id === app.id).application = app;
  await page.route('**/api/application-state*', route => route.fulfill({ json: snapshot }));
  await page.route('**/api/discover/apps', route => route.fulfill({ json: discover }));
  const open = { id: 'open', label: 'Open', kind: 'external', href: 'https://canonical.example', method: null, disabled: false, reason: '' };
  for (const condition of ['ready', 'stopped', 'busy', 'disabled'] as const) {
    await page.setViewportSize({ width: 1440, height: 960 });
    app.runtime!.state = condition === 'stopped' ? 'stopped' : 'ready';
    app.operation = condition === 'busy' ? { kind: 'backing_up', label: 'Creating backup' } : { kind: 'idle' };
    app.availableActions = condition === 'ready' ? [open] : condition === 'disabled' ? [{ ...open, disabled: true, reason: 'Not available' }] : [];
    const assertOpen = async (surface: Locator) => {
      const links = surface.getByRole('link', { name: /^Open(?: app| Vaultwarden| password manager)?$/ });
      if (condition === 'ready') {
        await expect(links.first()).toBeVisible();
        for (const link of await links.all()) await expect(link).toHaveAttribute('href', open.href);
      } else {
        await expect(links).toHaveCount(0);
      }
    };
    await page.goto('/home');
    await expect(page.getByRole('region', { name: 'Your Apps' })).toContainText('Vaultwarden');
    await assertOpen(page.getByRole('region', { name: 'Your Apps' }));
    await page.getByRole('region', { name: 'Your Apps' }).getByRole('link', { name: 'View all', exact: true }).click();
    for (const layout of ['Grid view', 'List view']) {
      await page.getByRole('radio', { name: layout }).click();
      await assertOpen(page.getByRole('main').last());
    }
    await page.goto('/apps?focus=managed%3Avaultwarden');
    await expect(page.getByRole('dialog', { name: /Vaultwarden/ })).toBeVisible();
    await assertOpen(page.getByRole('dialog'));
    await page.getByRole('tab', { name: 'Guide', exact: true }).click();
    await assertOpen(page.getByRole('dialog'));
    await page.getByRole('tab', { name: 'Links', exact: true }).click();
    await page.getByText('Other addresses', { exact: true }).click();
    await assertOpen(page.getByRole('dialog'));
    await page.goto('/access');
    await expect(page.getByRole('button', { name: /^Review Vaultwarden\./ })).toBeVisible();
    await assertOpen(page.getByRole('main').last());
    await page.goto('/discover');
    await page.getByRole('combobox', { name: 'Catalog', exact: true }).click();
    await page.getByRole('option', { name: 'All apps', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Select Vaultwarden', exact: true })).toBeVisible();
    await assertOpen(page.getByRole('main').last());
    await page.setViewportSize({ width: 1024, height: 960 });
    await page.goto('/discover?detail=vaultwarden');
    const detail = page.getByRole('dialog');
    await expect(detail.getByText('Already installed', { exact: true })).toBeVisible();
    await assertOpen(detail);
    await expect(detail.getByRole('link', { name: 'Manage in My Apps', exact: true })).toHaveAttribute('href', app.primaryAction.href!);
  }
});

test('app menu explains disabled mutations and dispatches enabled lifecycle actions without API navigation', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 960 });
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  const app = snapshot.applications.find((item) => item.relationship === 'managed')!;
  app.availableActions.push({ id: 'settings', label: 'Settings', kind: 'action', href: '/api/apps/vaultwarden/settings', method: 'PUT', disabled: true, reason: 'The original Compose file is missing.' });
  await page.route('**/api/application-state*', route => route.fulfill({ json: snapshot }));
  const settingsRequests: string[] = [];
  page.on('request', request => { if (request.url().endsWith('/api/apps/vaultwarden/settings')) settingsRequests.push(request.method()); });
  await page.goto('/apps');
  await page.getByRole('radio', { name: 'Grid view' }).click();
  await page.getByRole('button', { name: `${app.name} actions`, exact: true }).click();
  const settings = page.getByRole('menuitem', { name: 'Settings', exact: true });
  await expect(settings).toBeDisabled();
  await expect(settings).not.toHaveAttribute('href');
  await page.getByLabel('The original Compose file is missing.', { exact: true }).focus();
  await expect(page.getByRole('tooltip')).toContainText('The original Compose file is missing.');
  await page.keyboard.press('Enter');
  expect(settingsRequests).toEqual([]);
  await page.route('**/api/apps/vaultwarden/restart', route => route.fulfill({ json: {
    jobId: 'restart-vaultwarden', type: 'restart_app', subjectId: 'vaultwarden', status: 'running',
    currentStep: 'Restarting app', steps: [], createdAt: '2025-01-15T12:00:00Z', updatedAt: '2025-01-15T12:00:00Z', error: null,
  } }));
  const request = page.waitForRequest(request => new URL(request.url()).pathname === '/api/apps/vaultwarden/restart' && request.method() === 'POST');
  await page.getByRole('menuitem', { name: 'Restart', exact: true }).click();
  await request;
  await expect(page).toHaveURL(/\/apps$/);
  await expect(page.locator('[data-sonner-toast]')).toContainText('Restart');
  await page.route('**/api/apps/vaultwarden/restart', route => route.fulfill({ status: 503, json: { message: 'Docker is unavailable.' } }));
  await page.getByRole('button', { name: `${app.name} actions`, exact: true }).click();
  await page.getByRole('menuitem', { name: 'Restart', exact: true }).click();
  await expect(page.locator('[data-sonner-toast]')).toContainText('Docker is unavailable.');
  await expect(page).toHaveURL(/\/apps$/);
});

test('Discover uses the same ownership and Open actions as Home even when catalog data lags', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.setViewportSize({ width: 1440, height: 960 });
  await page.goto('/home');
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  const managed = snapshot.applications.find(app => app.relationship === 'managed')!;
  const foreign = snapshot.applications.find(app => app.relationship === 'recovery_required')!;
  const catalog: DiscoverAppView[] = await page.evaluate(async () => (await fetch('/api/discover/apps')).json());
  for (const view of catalog) {
    const outdated = view.app.id === managed.id ? foreign : managed;
    view.application = { ...outdated, id: view.app.id, name: view.app.name };
  }
  await page.route('**/api/discover/apps', route => route.fulfill({ json: catalog }));
  const previews: string[] = [];
  page.on('request', request => {
    if (request.url().endsWith('/install-preview')) previews.push(request.url());
  });
  await page.goto('/discover');
  await page.getByRole('combobox', { name: 'Catalog' }).click();
  await page.getByRole('option', { name: 'All apps' }).click();
  const card = page.getByRole('article').filter({ has: page.getByRole('button', { name: 'Select Immich' }) });
  await expect(card).toContainText(foreign.relationshipLabel);
  await expect(card.getByRole('link', { name: /Open/ })).toHaveCount(0);
  await page.getByRole('button', { name: /^Select Vaultwarden/ }).click();
  const selected = page.getByRole('button', { name: /^Select Vaultwarden/ });
  await expect(selected).toHaveAttribute('aria-pressed', 'true');
  await card.hover();
  await expect(selected).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByLabel('Selected Discover app', { exact: true })).toContainText('Vaultwarden');
  await card.getByRole('button', { name: 'Select Immich' }).click();
  await expect(page.getByLabel('Selected Discover app', { exact: true })).toContainText('Immich');
  expect(previews).toEqual([]);
});

test('launcher cards keep selection, geometry and focus while hovering without backdrop filters', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.setViewportSize({ width: 1440, height: 960 });
  for (const route of ['/home', '/apps', '/discover']) {
    await page.goto(route);
    if (route === '/discover') {
      await page.getByRole('combobox', { name: 'Catalog' }).click();
      await page.getByRole('option', { name: 'All apps' }).click();
    }
    const card = page.locator('[class~="group/app-card"]').filter({ hasText: 'Vaultwarden' }).first();
    await expect(card).toBeVisible();
    // Changing the catalog reloads the extension above the grid. Measure only hover.
    await expect(page.locator('[data-extension-state="loading"]')).toHaveCount(0);
    const trigger = card.locator(':scope > :is(a,button)').first();
    await trigger.focus();
    const initial = await card.boundingBox();
    await card.hover();
    await expect(trigger).toBeFocused();
    await expect(card).toHaveCSS('translate', 'none');
    await expect(card).toHaveCSS('transition-duration', '0s');
    expect(await card.boundingBox()).toEqual(initial);
    expect(await card.evaluate(element => [...element.querySelectorAll('*')].some(child =>
      getComputedStyle(child).backdropFilter !== 'none'))).toBe(false);
    await expect(card.getByRole('button', { name: /^Copy Vaultwarden/ })).toHaveCSS('opacity', '1');
  }
});

test('warm navigation keeps the latest inventory across Home, My Apps and Discover', async ({ page }) => {
  await installMockApi(page, 'idle');
  let catalogs = 0;
  page.on('request', request => {
    if (new URL(request.url()).pathname === '/api/discover/apps') catalogs++;
  });
  const warm = page.waitForResponse(response => response.url().endsWith('/api/discover/apps'));
  await page.goto('/home');
  await warm;
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  const app = snapshot.applications.find(item => item.relationship === 'managed')!;
  app.name = app.runtime!.appName = 'Renamed vault';
  snapshot.updatedAt = '2025-01-16T12:00:00Z';
  await page.route('**/api/application-state/refresh', route => route.fulfill({ json: snapshot }));
  const refresh = async () => {
    await page.getByRole('button', { name: 'App information', exact: true }).click();
    await page.getByRole('button', { name: 'Refresh app information' }).click();
    await page.keyboard.press('Escape');
  };
  await refresh();
  await expect(page.getByRole('region', { name: 'Your Apps' })).toContainText(app.name);
  await page.getByRole('link', { name: 'My Apps', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Manage Renamed vault', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'Discover', exact: true }).first().click();
  const catalog = page.getByRole('combobox', { name: 'Catalog' });
  await catalog.focus();
  await page.keyboard.press('Enter');
  await page.getByRole('option', { name: 'All apps' }).click();
  await expect(page.getByRole('button', { name: 'Select Renamed vault', exact: true })).toBeVisible();
  expect(catalogs).toBe(1);

  snapshot.updatedAt = '2025-01-14T12:00:00Z';
  app.name = app.runtime!.appName = 'Older vault';
  await refresh();
  await expect(page.getByRole('button', { name: 'App refresh paused' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Select Renamed vault', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'Home', exact: true }).first().click();
  await expect(page.getByRole('region', { name: 'Your Apps' })).toContainText('Renamed vault');
});

test('Home and Activity share the running job and return keyboard focus on mobile', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  await installMockApi(page, 'ready');
  await page.goto('/home');
  const activity = page.getByRole('region', { name: 'Home activity' });
  await expect(activity).toContainText('Creating the encrypted archive.');
  const progress = activity.getByRole('button', { name: 'View progress' });
  await progress.press('Enter');
  await expect(page.getByRole('tab', { name: 'Now' })).toHaveAttribute('aria-selected', 'true');
  await page.keyboard.press('Escape');
  await expect(progress).toBeFocused();
  await expectNoHorizontalOverflow(page);
});

test('owner can hide and restore Home shortcuts without removing the managed app', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/apps');
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  const app = snapshot.applications.find(item => item.relationship === 'managed')!;
  snapshot.applications = [app];
  await page.route('**/api/application-state**', route => {
    const request = route.request();
    if (request.method() === 'PUT') {
      const url = new URL(request.url());
      expect(url.pathname).toBe(`/api/application-state/${app.id}/home`);
      expect(url.searchParams.get('instanceId')).toBe(app.appInstanceId);
      app.hiddenFromHome = url.searchParams.get('visible') === 'false';
    }
    return route.fulfill({ json: snapshot });
  });
  for (const hide of [true, false]) {
    await page.goto('/apps');
    await page.getByRole('button', { name: 'Home shortcuts' }).press('Enter');
    const dialog = page.getByRole('dialog', { name: 'Home shortcuts' });
    await dialog.getByRole('button', { name: hide ? /^Hide / : /^Show / }).click();
    await expect(dialog.getByRole('button', { name: hide ? /^Show / : /^Hide / })).toBeEnabled();
    await page.keyboard.press('Escape');
    await page.getByRole('navigation', { name: 'Primary navigation' }).getByRole('link', { name: 'Home', exact: true }).click();
    const tiles = page.getByRole('region', { name: 'Your Apps' });
    await expect(tiles).toContainText(hide ? 'All shortcuts are hidden' : app.name);
    await expect(tiles).not.toContainText('No apps installed');
  }
});

test('Advanced persists across mobile, desktop and reload without changing owner access', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  await installMockApi(page, 'idle');
  await page.goto('/home');
  await page.getByRole('button', { name: 'Open navigation' }).click();
  const nav = page.getByRole('navigation', { name: 'Primary navigation' });
  const advanced = nav.getByRole('button', { name: 'Advanced' });
  await expect(advanced).toHaveAttribute('aria-expanded', 'false');
  await advanced.press('Enter');
  await expectNoHorizontalOverflow(page);
  await page.setViewportSize({ width: 1440, height: 960 });
  await page.reload();
  await expect(advanced).toHaveAttribute('aria-expanded', 'true');
  await page.getByRole('region', { name: 'System Status' }).getByRole('link', { name: /Storage/ }).click();
  await expect(page).toHaveURL(/\/storage$/);
  await advanced.press('Space');
  await expect(nav.getByRole('link', { name: 'Storage' })).toBeHidden();
  await expect(page.getByRole('heading', { name: 'Storage', exact: true })).toBeVisible();
});

test('shortcut changes are blocked on stale data and a failed save keeps the previous choice', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  for (const stale of [true, false]) {
    await installMockApi(page, stale ? 'app-state-stale' : 'idle');
    await page.route('**/api/application-state/vaultwarden/home*', route => route.fulfill({ status: 409, json: { message: 'App changed. Refresh My Apps.' } }));
    await page.goto('/apps');
    await page.getByRole('button', { name: 'Home shortcuts' }).click();
    const dialog = page.getByRole('dialog', { name: 'Home shortcuts' });
    const hide = dialog.getByRole('button', { name: /^Hide Vaultwarden/ });
    if (stale) {
      await expect(hide).toBeDisabled();
      await expect(dialog).toContainText('Refresh app information');
    } else {
      await hide.click();
      await expect(page.locator('[data-sonner-toast]')).toBeVisible();
      await expect(hide).toBeEnabled();
    }
    await expectNoHorizontalOverflow(page);
    await page.keyboard.press('Escape');
    await page.unrouteAll({ behavior: 'wait' });
  }
});

test('Home shows Compose launch and management links with server shortcuts', async ({ page }) => {
  await installMockApi(page, 'idle');
  const project = { id: 'homebox', name: 'Homebox', template: 'homebox', status: 'Running', services: ['web'], images: [], volumes: ['data'],
    address: '0.0.0.0', port: 18081, privateAccess: true, privateUrl: 'https://server.example.ts.net:18081' };
  const projects = [project, { ...project, id: 'second', name: 'Second', status: 'Stopped' }];
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    projects, applications: [], stale: false, refreshStatus: 'idle', updatedAt: new Date().toISOString(),
  } }));
  await page.goto('/home');
  await expect(page.getByText('1 of 2 apps running', { exact: false })).toBeVisible();
  const apps = page.getByRole('region', { name: 'Your Apps' });
  await expect(apps.getByRole('link', { name: 'Open Homebox' })).toHaveAttribute('href', project.privateUrl);
  await expect(apps.getByRole('link', { name: 'Manage Second' })).toHaveAttribute('href', '/apps?focus=managed%3Asecond&panel=manage');
  const status = page.getByRole('region', { name: 'System Status' });
  for (const path of ['storage', 'access', 'backups']) await expect(status.locator('a[href="/' + path + '"]')).toBeVisible();
  await expect(page.getByRole('link', { name: 'View all' })).toHaveAttribute('href', '/activity');
  await page.setViewportSize({ width: 390, height: 844 });
  await expectNoHorizontalOverflow(page);
});

import { expect, test, type Locator, type Page } from 'playwright/test';
import type { ApplicationState } from '../src/types/applicationState';
import { applicationForProject, expectNoHorizontalOverflow, installMockApi } from './support/mockApi';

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

const vault = {
  id: 'project-example', template: 'vaultwarden', name: 'Vaultwarden', status: 'Running', port: 18080,
  address: '127.0.0.1', privateAccess: true, privateUrl: 'https://canonical.example.ts.net:18080',
  images: ['example'], volumes: ['data'], services: ['web'],
};

async function inventory(page: Page, project = { ...vault }) {
  await installMockApi(page, 'idle');
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [
    { id: 'vaultwarden', name: 'Vaultwarden', category: 'Security', description: 'My vault.', fields: [] },
  ] }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    applications: [applicationForProject(project)], updatedAt: new Date().toISOString(), refreshStatus: 'idle',
  } }));
}

test('Home and My Apps keep the same managed app visible across runtime states', async ({ page }) => {
  const project = { ...vault };
  await inventory(page, project);
  for (const status of ['Starting', 'Check services', 'Stopped', 'Running']) {
    project.status = status;
    await page.goto('/apps');
    await expect(page.getByRole('article').getByRole('status')).toContainText(status);
    await page.getByRole('navigation', { name: 'Primary navigation' }).getByRole('link', { name: 'Home', exact: true }).click();
    const launcher = page.getByRole('region', { name: 'Your Apps' });
    await expect(launcher).toContainText(project.name);
    await expect(launcher).toContainText(status);
    if (status === 'Running') {
      await expect(launcher.getByRole('link', { name: 'Open Vaultwarden' })).toHaveAttribute('href', vault.privateUrl);
    } else {
      await expect(launcher.getByRole('link', { name: 'Open Vaultwarden' })).toHaveCount(0);
      const manage = launcher.getByRole('link', { name: 'Manage Vaultwarden' });
      await expect(manage).toHaveAttribute('href', '/apps?focus=managed%3Aproject-example&panel=manage');
      await manage.click();
      await expect(page.getByRole('dialog', { name: 'Vaultwarden' })).toBeVisible();
    }
  }
  await page.setViewportSize({ width: 390, height: 844 });
  await expectNoHorizontalOverflow(page);
});

test('canonical Open follows the verified route across Home, My Apps, Access and Discover management', async ({ page }) => {
  await inventory(page);
  const managed = applicationForProject(vault);
  // A saved plan might still name a private endpoint that is no longer verified.
  const route = managed.project.accessRoute;
  await page.route('**/api/application-state*', request => request.fulfill({ json: {
    applications: [managed], updatedAt: new Date().toISOString(), refreshStatus: 'idle',
  } }));
  for (const ready of [true, false]) {
    route.privateLinkStatus = ready ? 'verified' : 'missing';
    route.primaryOpenUrl = ready ? vault.privateUrl : null;
    route.privateUrl = ready ? vault.privateUrl : null;
    const check = async (link: Locator) => {
      if (ready) await expect(link).toHaveAttribute('href', vault.privateUrl);
      else await expect(link).toHaveCount(0);
    };
    for (const path of ['/home', '/apps', '/access']) {
      await page.goto(path);
      await expect(page.getByText('Vaultwarden', { exact: true }).first()).toBeVisible();
      await check(page.getByRole('link', { name: path === '/apps' ? 'Open' : 'Open Vaultwarden', exact: true }));
    }
    await page.goto('/discover');
    await page.getByRole('link', { name: 'Manage Vaultwarden' }).click();
    const dialog = page.getByRole('dialog', { name: 'Vaultwarden' });
    await expect(dialog).toBeVisible();
    await check(dialog.getByRole('link', { name: 'Open app', exact: true }));
  }
});

test('an active snapshot operation still blocks launch and changes before the job list arrives', async ({ page }) => {
  await inventory(page);
  const app = applicationForProject(vault);
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    applications: [{ ...app, operation: { kind: 'backing_up', label: 'Creating backup' } }],
    updatedAt: new Date().toISOString(),
  } }));
  await page.goto('/home');
  await expect(page.getByRole('region', { name: 'Your Apps' })).toContainText('Creating backup');
  await page.getByRole('link', { name: 'Manage Vaultwarden' }).click();
  const dialog = page.getByRole('dialog', { name: 'Vaultwarden' });
  await expect(dialog.getByRole('button', { name: 'Restart', exact: true })).toBeDisabled();
  await expect(dialog.getByRole('link', { name: 'Open app' })).toHaveCount(0);
  await page.goto('/access');
  await expect(page.getByRole('article', { name: 'Vaultwarden' })).toHaveAttribute('draggable', 'false');
  await expect(page.getByRole('link', { name: 'Open Vaultwarden' })).toHaveCount(0);
});

test('Manage confirms a restart of the selected project and keeps failures on the app', async ({ page }) => {
  await inventory(page);
  const submissions: string[] = [];
  await page.route('**/api/discover/projects/project-example/restart', route => {
    submissions.push(route.request().method());
    return route.fulfill({ status: 503, json: { message: 'Docker is unavailable.' } });
  });
  await page.goto('/apps');
  await page.getByRole('link', { name: 'Manage Vaultwarden' }).click();
  const dialog = page.getByRole('dialog', { name: 'Vaultwarden' });
  await dialog.getByRole('button', { name: 'Restart', exact: true }).click();
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  expect(submissions).toEqual([]);
  await dialog.getByRole('button', { name: 'Restart', exact: true }).click();
  await dialog.getByRole('button', { name: 'Restart app', exact: true }).click();
  await expect(dialog.getByRole('alert')).toContainText('Docker is unavailable.');
  expect(submissions).toEqual(['POST']);
  await expect(page).toHaveURL(/\/apps\?focus=managed%3Aproject-example/);
});

test('Discover separates managed templates from foreign app evidence without starting a preview', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  snapshot.applications.find(app => app.relationship === 'managed')!.project!.template = 'vaultwarden';
  await page.route('**/api/application-state*', route => route.fulfill({ json: snapshot }));
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [
    { id: 'vaultwarden', name: 'Vaultwarden', category: 'Security', description: 'My vault.', fields: [] },
    { id: 'immich', name: 'Immich', category: 'Photos', description: 'Photos.', fields: [] },
  ] }));
  const previews: string[] = [];
  page.on('request', request => {
    if (request.url().endsWith('/preview')) previews.push(request.url());
  });
  await page.goto('/discover');
  await expect(page.getByRole('link', { name: 'Manage Vaultwarden' })).toHaveAttribute('href', '/apps?focus=managed%3Aproject-example');
  const review = page.getByRole('link', { name: 'Review Immich' });
  await expect(review).toContainText('Found on this server');
  await review.click();
  await expect(page.getByText('Immich · Recovery required')).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  expect(previews).toEqual([]);
});

test('launcher cards keep focus and geometry while hovering', async ({ page }) => {
  await inventory(page);
  for (const path of ['/home', '/apps', '/discover']) {
    await page.goto(path);
    const trigger = page.getByRole('link', { name: path === '/home' ? 'Open Vaultwarden' : 'Manage Vaultwarden' });
    await trigger.focus();
    const initial = await trigger.boundingBox();
    await trigger.hover();
    await expect(trigger).toBeFocused();
    expect(await trigger.boundingBox()).toEqual(initial);
  }
});

test('warm navigation keeps the latest inventory across Home, My Apps and Discover', async ({ page }) => {
  await inventory(page);
  let catalogs = 0;
  page.on('request', request => {
    if (new URL(request.url()).pathname === '/api/discover/projects') catalogs++;
  });
  await page.goto('/home');
  await expect(page.getByRole('link', { name: 'Open Vaultwarden' })).toBeVisible();
  let old = false;
  await page.route('**/api/application-state/refresh', route => route.fulfill({ json: {
    applications: [applicationForProject({ ...vault, name: old ? 'Older vault' : 'Renamed vault' })],
    updatedAt: new Date(Date.now() + (old ? -60_000 : 60_000)).toISOString(),
  } }));
  const refresh = async () => {
    await page.getByRole('button', { name: 'App information', exact: true }).click();
    await page.getByRole('button', { name: 'Refresh app information' }).click();
    await page.keyboard.press('Escape');
  };
  const nav = page.getByRole('navigation', { name: 'Primary navigation' });
  await refresh();
  await expect(page.getByRole('region', { name: 'Your Apps' })).toContainText('Renamed vault');
  await nav.getByRole('link', { name: 'My Apps', exact: true }).click();
  await expect(page.getByRole('link', { name: 'Manage Renamed vault', exact: true })).toBeVisible();
  await nav.getByRole('link', { name: 'Discover', exact: true }).click();
  await expect(page.getByRole('link', { name: 'Manage Vaultwarden' })).toHaveAttribute('href', '/apps?focus=managed%3Aproject-example');
  expect(catalogs).toBe(1);
  old = true;
  await refresh();
  await expect(page.getByRole('button', { name: 'App refresh paused' })).toBeVisible();
  await nav.getByRole('link', { name: 'Home', exact: true }).click();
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
    await page.getByRole('link', { name: /^Manage Vaultwarden/ }).press('Enter');
    const dialog = page.getByRole('dialog', { name: /Vaultwarden/ });
    await dialog.getByRole('button', { name: hide ? /^Hide / : /^Show / }).click();
    await expect(dialog.getByRole('button', { name: hide ? /^Show / : /^Hide / })).toBeEnabled();
    await page.keyboard.press('Escape');
    await page.getByRole('navigation', { name: 'Primary navigation' }).getByRole('link', { name: 'Home', exact: true }).click();
    const tiles = page.getByRole('region', { name: 'Your Apps' });
    await expect(tiles).toContainText(hide ? 'No apps on Home' : app.name);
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
    await page.route('**/api/application-state/project-example/home*', route => route.fulfill({ status: 409, json: { message: 'App changed. Refresh My Apps.' } }));
    await page.goto('/apps');
    await page.getByRole('link', { name: /^Manage Vaultwarden/ }).click();
    const dialog = page.getByRole('dialog', { name: /Vaultwarden/ });
    const hide = dialog.getByRole('button', { name: 'Hide from Home' });
    if (stale) {
      await expect(hide).toHaveCount(0);
      await expect(dialog).toContainText('App information is out of date');
    } else {
      await hide.click();
      await expect(dialog.getByRole('alert')).toContainText('App changed. Refresh My Apps.');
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
    applications: projects.map(applicationForProject), stale: false, refreshStatus: 'idle', updatedAt: new Date().toISOString(),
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

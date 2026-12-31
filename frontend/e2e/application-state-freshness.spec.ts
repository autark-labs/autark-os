import { expect, test } from 'playwright/test';
import type { ApplicationState } from '../src/types/applicationState';
import { expectNoHorizontalOverflow, installMockApi } from './support/mockApi';

const appStateConsumerRoutes = [
  '/home',
  '/apps',
  '/discover',
  '/access',
  '/backups',
  '/storage',
  '/activity',
  '/diagnostics',
];

test('every app-state surface identifies preserved data as out of date', async ({ page }) => {
  await installMockApi(page, 'app-state-stale');

  for (const path of appStateConsumerRoutes) {
    await page.goto(path, { waitUntil: 'domcontentloaded' });
    await page.getByRole('button', { name: 'App refresh paused', exact: true }).click();
    await expect(page.getByText(/App information may be out of date/)).toBeVisible();
    await page.keyboard.press('Escape');
    await expectNoHorizontalOverflow(page);
  }
});

test('a failed first snapshot never renders the My Apps empty state as current', async ({ page }) => {
  await installMockApi(page, 'app-state-unavailable');
  await page.goto('/apps', { waitUntil: 'domcontentloaded' });

  await expect(page.getByText('Current app information is unavailable', { exact: true })).toBeVisible();
  await expect(page.getByText('No apps installed yet', { exact: true })).toBeHidden();
  await expect(page.getByRole('button', { name: 'Try again', exact: true })).toBeVisible();
  await expectNoHorizontalOverflow(page);

  await page.goto('/home', { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('button', { name: 'App information unavailable' })).toBeVisible();
  await expect(page.getByText('No apps installed yet', { exact: true })).toBeHidden();

  await page.goto('/apps', { waitUntil: 'domcontentloaded' });
  await page.getByRole('button', { name: 'Try again', exact: true }).click();
  await expect(page.getByText('Current app information is unavailable', { exact: true })).toBeHidden();
  await expect(page.getByText('Vaultwarden with a deliberately long self-hosted service name', { exact: true }).first()).toBeVisible();
});

test('focused Settings keeps the canonical warning visible', async ({ page }) => {
  await installMockApi(page, 'app-state-stale');
  await page.goto('/settings', { waitUntil: 'domcontentloaded' });

  const settingsDialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await expect(settingsDialog).toBeVisible();
  await settingsDialog.getByRole('button', { name: 'App refresh paused', exact: true }).click();
  await expect(page.getByText(/App information may be out of date/)).toBeVisible();

});

test('a failed manual refresh is shared and a successful poll clears it everywhere', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/home');
  await expect(page.getByRole('button', { name: 'App information', exact: true })).toBeVisible();
  await page.route('**/api/application-state/refresh', route => route.fulfill({ status: 503, json: { message: 'App refresh failed' } }));
  await page.getByRole('button', { name: 'Open settings', exact: true }).click();
  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await dialog.getByRole('button', { name: 'App information', exact: true }).click();
  await page.getByRole('button', { name: 'Refresh app information', exact: true }).click();
  await expect(page.getByRole('button', { name: 'App refresh paused', exact: true, includeHidden: true })).toHaveCount(2);
  await page.waitForResponse(response => new URL(response.url()).pathname === '/api/application-state' && response.request().method() === 'GET');
  await expect(page.getByRole('button', { name: 'App information', exact: true, includeHidden: true })).toHaveCount(2);
  await expect(page.getByText('App information is up to date.', { exact: true })).toBeVisible();
});

for (const path of ['/home', '/access']) {
  for (const scenario of ['app-state-unavailable', 'idle'] as const) {
  test(`${path} explains unavailable app content and retries after ${scenario === 'idle' ? 'transport' : 'canonical'} failure`, async ({ page }) => {
    await installMockApi(page, scenario);
    if (scenario === 'idle') await page.route(/\/api\/application-state(?:\?.*)?$/, route => route.fulfill({ status: 503, json: { message: 'Inventory unavailable' } }));
    await page.goto(path);
    await expect(page.getByRole('alert')).toContainText(/app information is unavailable/i);
    await expect(page.getByText('No apps installed yet', { exact: true })).toHaveCount(0);
    await expect(page.getByText('No services match these filters.', { exact: true })).toHaveCount(0);
    await page.getByRole('button', { name: 'Try again', exact: true }).click();
    await expect(page.getByRole('alert')).toHaveCount(0);
    await expect(page.getByRole('link', { name: 'Open Vaultwarden with a deliberately long self-hosted service name', exact: true }).first()).toBeVisible();
  });
  }
}

test('a failed background poll preserves the launcher and a newer poll restores current status', async ({ page }) => {
  test.setTimeout(40_000);
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const app = page.getByRole('link', { name: 'Open Vaultwarden with a deliberately long self-hosted service name', exact: true }).first();
  await expect(app).toBeVisible();
  let fail = true;
  await page.route(/\/api\/application-state(?:\?.*)?$/, route => fail ? route.fulfill({ status: 503, json: { message: 'Poll failed' } }) : route.fallback());
  await expect(page.getByRole('button', { name: 'App refresh paused', exact: true })).toBeVisible({ timeout: 15_000 });
  await expect(app).toBeHidden();
  await expect(page.getByRole('region', { name: 'Your Apps' })).toContainText('Last known');
  await expect(page.getByRole('link', { name: /^Manage Vaultwarden/ })).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
  fail = false;
  await expect(page.getByRole('button', { name: 'App information', exact: true })).toBeVisible({ timeout: 15_000 });
  await expect(app).toBeVisible();
});

test('Home distinguishes a loading inventory from a confirmed empty inventory', async ({ page }) => {
  await installMockApi(page, 'empty');
  let finishRequest!: () => void;
  const pending = new Promise<void>(resolve => { finishRequest = resolve; });
  await page.route(/\/api\/application-state(?:\?.*)?$/, async route => { await pending; await route.fallback(); });
  await page.goto('/home', { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('status')).toContainText('Checking apps');
  await expect(page.getByText('No apps installed yet', { exact: true })).toHaveCount(0);
  finishRequest();
  await expect(page.getByText('No apps installed yet', { exact: true })).toBeVisible();
  await expect(page.getByRole('alert')).toHaveCount(0);
});

test('Settings does not invent app counts before inventory is available', async ({ page }) => {
  await installMockApi(page, 'app-state-unavailable');
  await page.goto('/settings');
  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  for (const [group, label] of [[/Apps.*Managed app defaults/, 'Repair coverage'], [/Network.*Local links/, 'Private apps']] as const) {
    await dialog.getByRole('button', { name: group }).click();
    await expect(dialog.getByText(label, { exact: true }).locator('../..')).toContainText('App information unavailable');
  }
  await dialog.getByRole('button', { name: 'App information unavailable', exact: true }).click();
  await page.getByRole('button', { name: 'Refresh app information', exact: true }).click();
  await expect(dialog.getByText('Private apps', { exact: true }).locator('../..')).not.toContainText('unavailable');
});

test('Diagnostics keeps independent support tools but does not claim missing app data is healthy', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route(/\/api\/application-state(?:\?.*)?$/, route => route.fulfill({ status: 503, json: { message: 'Inventory unavailable' } }));
  await page.goto('/diagnostics');
  await expect(page.getByRole('region', { name: 'System summary', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'System details', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Current app information is unavailable');
  await expect(page.getByText('No apps require ownership review.', { exact: true })).toHaveCount(0);
  await expect(page.getByText('Tailscale details', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Try again', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expect(page.getByText('App ownership details', { exact: true })).toBeVisible();
});

test('Activity keeps independent history but distinguishes unavailable app metrics from no samples', async ({ page }) => {
  await installMockApi(page, 'app-state-unavailable');
  await page.goto('/activity');
  await page.getByRole('tab', { name: 'System metrics', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Current app information is unavailable');
  await expect(page.getByText('No app resource samples', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Try again', exact: true }).click();
  await expect(page.getByRole('alert')).toHaveCount(0);
  await expect(page.getByText('Latest confirmed samples', { exact: true })).toBeVisible();
});

test('Access keeps network troubleshooting usable without app inventory', async ({ page }) => {
  await installMockApi(page, 'app-state-unavailable');
  await page.goto('/access?tab=devices');
  await expect(page.getByText('Your devices', { exact: true })).toBeVisible();
  await page.getByRole('tab', { name: 'Tailscale setup', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Tailscale setup', exact: true })).toBeVisible();
  await page.getByRole('tab', { name: 'Apps', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Current app information is unavailable');
});

test('one inventory keeps foreign evidence separate from managed controls, protection and telemetry', async ({ page }) => {
  test.setTimeout(60_000);
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  const managed = snapshot.applications.find(app => app.relationship === 'managed')!;
  const found = snapshot.applications.find(app => app.relationship === 'blocked' && app.evidence)!;
  managed.runtime!.backupProtection = 'protected_by_restore_point';
  snapshot.applications.push({
    ...found, id: 'project-blocked', catalogAppId: null, name: 'Registered app', relationship: 'blocked', evidence: null,
    relationshipLabel: 'Ownership unverified', relationshipDescription: 'Check registration and storage in Diagnostics.',
    primaryAction: { ...found.primaryAction, href: '/diagnostics', label: 'Review in Diagnostics' },
  });
  await page.route('**/api/application-state*', route => route.fulfill({ json: snapshot }));

  await page.goto('/home');
  const launcher = page.getByRole('region', { name: 'Your Apps' });
  await expect(launcher).toContainText(managed.name);
  await expect(launcher).not.toContainText(found.name);
  await page.goto('/apps');
  await expect(page.getByText(managed.name, { exact: true }).first()).toBeVisible();
  await expect(page.getByRole('button', { name: found.name + ' actions' })).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Review in Diagnostics' })).toHaveAttribute('href', '/diagnostics');
  await page.goto('/discover');
  await expect(page.getByRole('link', { name: 'Review Immich', exact: true }).first()).toHaveAttribute('href', /immich/);
  await expect(page.getByRole('button', { name: 'Set up Immich' })).toHaveCount(0);
  await page.goto('/access');
  await expect(page.getByRole('button', { name: /^Change access for Vaultwarden/ })).toBeVisible();
  await expect(page.getByRole('button', { name: /^Change access for Immich/ })).toHaveCount(0);

  await page.goto('/settings');
  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await dialog.getByRole('button', { name: /^Backups/ }).click();
  await expect(dialog.getByText(/schedule regular backups/)).toBeVisible();
  await page.goto('/backups');
  await expect(page.getByRole('region', { name: 'Backup explorer' })).toBeVisible();
  await page.goto('/storage?tab=apps&app=vaultwarden');
  await expect(page.getByText('Legacy app folder', { exact: true })).toBeVisible();
  await page.goto('/activity');
  await page.getByRole('tab', { name: 'System metrics' }).click();
  await expect(page.getByText('Latest confirmed samples')).toBeVisible();
  await page.goto('/diagnostics');
  await page.getByRole('button', { name: 'System details' }).click();
  await page.getByRole('button', { name: 'App ownership details' }).click();
  await expect(page.getByText(found.relationshipDescription, { exact: true })).toBeVisible();
  await expect(page.getByText('Check registration and storage in Diagnostics.')).toBeVisible();
  await expect(page.getByText(managed.relationshipDescription, { exact: true })).toHaveCount(0);
});

test('Home opens a private app, then offers management after stopping and clears it after deletion', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const snapshot: ApplicationState = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  const project = snapshot.applications.find(app => app.relationship === 'managed')!.project!;
  await page.route('**/api/application-state*', route => route.fulfill({ json: snapshot }));
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole('link', { name: 'Open ' + project.name })).toHaveAttribute('href', project.accessRoute!.primaryOpenUrl!);
  await expectNoHorizontalOverflow(page);
  project.status = 'Stopped';
  project.accessRoute = null;
  await page.reload();
  await expect(page.getByRole('link', { name: 'Open ' + project.name })).toHaveCount(0);
  await page.getByRole('link', { name: 'Manage ' + project.name }).click();
  await expect(page.getByRole('dialog')).toContainText('Delete app permanently');
  await expect(page.getByRole('dialog')).toContainText('Remove containers');
  snapshot.applications = snapshot.applications.filter(app => app.id !== project.id);
  await page.goto('/home');
  await expect(page.getByRole('region', { name: 'Your Apps' })).toContainText('No apps installed yet');
  await expect(page.getByRole('link', { name: 'Manage ' + project.name })).toHaveCount(0);
});

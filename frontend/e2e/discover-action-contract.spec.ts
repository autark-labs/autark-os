import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { expect, test, type Page } from 'playwright/test';
import type { DiscoverAppView, DiscoverInstallPreview } from '../src/types/discover';
import { installMockApi, mockCatalogInventory } from './support/mockApi';

async function discoverFixture(page: Page) {
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const apps: DiscoverAppView[] = await page.evaluate(async () => (await fetch('/api/discover/apps')).json());
  await mockCatalogInventory(page, apps);
  await page.route('**/api/discover/apps', (route) => route.fulfill({ json: apps }));
  return apps;
}

for (const width of [1024, 1440]) {
  test(`${width}px install requires a successful preview before starting`, async ({ page }, testInfo) => {
    await page.setViewportSize({ width, height: 960 });
    const apps = await discoverFixture(page);
    const app = apps.find(view => view.application.id === 'immich')!.application;
    app.relationship = 'available';
    app.primaryAction = { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' };
    const preview: DiscoverInstallPreview = await page.evaluate(async () => (await fetch('/api/discover/apps/immich/install-preview', { method: 'POST' })).json());
    let releasePreview!: () => void;
    const pending = new Promise<void>(resolve => { releasePreview = resolve; });
    let offline = true;
    let previewRequests = 0;
    let installs = 0;
    let releaseInstall!: () => void;
    const submitting = new Promise<void>(resolve => { releaseInstall = resolve; });
    await page.route('**/api/discover/apps/immich/install-preview', async route => {
      previewRequests++;
      await pending;
      await route.fulfill(offline ? { status: 503, json: { message: 'Plan service unavailable' } } : { json: preview });
    });
    await page.route('**/api/discover/apps/immich/install', async route => {
      installs++;
      await submitting;
      return route.fulfill({ status: 409, json: { message: 'The host changed. Review installation again.' } });
    });
    await page.goto('/discover?detail=immich');
    const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
    await expect(controls).toBeVisible();
    await expect.poll(() => previewRequests).toBe(1);
    await expect(controls.getByRole('checkbox')).toHaveCount(0);
    await expect(controls.getByRole('button', { name: 'Install', exact: true })).toBeDisabled();
    await expect(controls).toContainText('Checking installation');
    await expect(controls).not.toContainText('Backup protection will be enabled');
    expect(installs).toBe(0);
    releasePreview();
    await expect(controls.getByRole('button', { name: 'Retry plan', exact: true })).toBeVisible();
    await expect(controls).toContainText('Plan service unavailable');
    offline = false;
    await controls.getByRole('button', { name: 'Retry plan', exact: true }).focus();
    await page.keyboard.press('Enter');
    await controls.getByText('What will change', { exact: true }).click();
    await controls.getByText('Source and permissions', { exact: true }).click();
    await expect(controls).toContainText('Port · 8080');
    await expect(controls).toContainText('Include this app in backups and recommend a first restore point.');
    await expect(controls).toContainText('Create a first restore point before making major changes.');
    await controls.screenshot({ path: testInfo.outputPath('verified-plan.png') });
    await controls.getByRole('button', { name: 'Install', exact: true }).click();
    await expect.poll(() => installs).toBe(1);
    await expect(controls.getByRole('button', { name: 'Installing...', exact: true })).toBeDisabled();
    offline = true;
    releaseInstall();
    await expect(page.locator('[data-sonner-toast]')).toContainText('The host changed');
    await expect(controls).toBeVisible();
    // A cached valid preview must not approve installation after a failed recheck.
    await expect(controls.getByRole('button', { name: 'Retry plan', exact: true })).toBeVisible();
    await expect(controls.getByRole('button', { name: 'Install', exact: true })).toBeDisabled();
    await expect(controls).not.toContainText('Create Immich as a managed');
    expect(installs).toBe(1);
  });

  test(`${width}px changed install choices require their own plan`, async ({ page }) => {
    await page.setViewportSize({ width, height: 960 });
    const apps = await discoverFixture(page);
    const view = apps.find(view => view.application.id === 'immich')!;
    view.application.relationship = 'available';
    view.application.primaryAction = { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' };
    view.setupSchema.inputs = [{ id: 'displayName', label: 'App name', type: 'text', tier: 'app_specific', required: true, defaultValue: 'Original library', help: 'Name this library.', options: [], showWhen: {} }];
    const preview: DiscoverInstallPreview = await page.evaluate(async () => (await fetch('/api/discover/apps/immich/install-preview', { method: 'POST' })).json());
    let releaseSlow!: () => void;
    const slow = new Promise<void>(resolve => { releaseSlow = resolve; });
    let slowRequests = 0;
    let slowResponses = 0;
    const installs: unknown[] = [];
    await page.route('**/api/discover/apps/immich/install-preview', async route => {
      const { answers } = route.request().postDataJSON();
      if (answers.displayName === 'Slow library') {
        slowRequests++;
        await slow;
      }
      await route.fulfill({ json: { ...preview, planId: answers.displayName, valid: Boolean(answers.displayName),
        blockingIssues: answers.displayName ? [] : [{ fieldId: 'displayName', severity: 'error', message: 'Enter an app name.' }],
        sections: preview.sections.map(section => section.id === 'create' ? { ...section, items: [{ label: `Create ${answers.displayName}`, tone: 'default' }] } : section),
      } });
      if (answers.displayName === 'Slow library') slowResponses++;
    });
    await page.route('**/api/discover/apps/immich/install', route => {
      installs.push(route.request().postDataJSON());
      return route.fulfill({ json: { jobId: 'chosen-install', type: 'install_app', subjectId: 'immich', status: 'running', steps: [], createdAt: '2025-01-15T12:00:00Z', updatedAt: '2025-01-15T12:00:00Z' } });
    });
    await page.goto('/discover?detail=immich');
    const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
    const install = controls.getByRole('button', { name: 'Install', exact: true });
    await expect(controls).toContainText('Create Original library');
    let savedName = 'Original library';
    for (const name of ['', 'Slow library', 'Final library']) {
      await page.evaluate(() => {
        document.addEventListener('focusin', function capture(event) {
          if (event.target instanceof HTMLInputElement && event.target.id === 'discover-app-setting-displayName') {
            event.target.dataset.valueOnFocus = event.target.value;
            document.removeEventListener('focusin', capture);
          }
        }, true);
      });
      await controls.getByRole('button', { name: 'Customize', exact: true }).click();
      const settings = page.getByRole('dialog', { name: 'Configure Immich', exact: true });
      const input = settings.getByRole('textbox', { name: 'App name', exact: true });
      await expect(input).toHaveAttribute('data-value-on-focus', savedName);
      await input.fill(name);
      savedName = name;
      await settings.getByRole('button', { name: 'Save settings', exact: true }).click();
      if (!name) {
        await expect(controls).toContainText('Enter an app name.');
        await expect(install).toBeDisabled();
      } else if (name === 'Slow library') {
        await expect.poll(() => slowRequests).toBeGreaterThan(0);
        await expect(controls).toContainText('Checking installation');
        await expect(install).toBeDisabled();
      }
      expect(installs).toHaveLength(0);
    }
    await expect(controls).toContainText('Create Final library');
    releaseSlow();
    await expect.poll(() => slowResponses).toBeGreaterThan(0);
    await expect(controls).not.toContainText('Create Slow library');
    await expect(install).toBeEnabled();
    await controls.getByRole('button', { name: 'Install', exact: true }).click();
    await expect.poll(() => installs.length).toBe(1);
    expect(installs[0]).toMatchObject({ planId: 'Final library', answers: { displayName: 'Final library' } });
    await expect(page.getByRole('dialog', { name: 'Install Immich' })).toHaveCount(0);
  });
}

test('a late preview for another app cannot authorize the current selection', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 960 });
  const apps = await discoverFixture(page);
  for (const view of apps) {
    view.application.relationship = 'available';
    view.application.name = view.app.name = view.application.id === 'immich' ? 'Immich' : 'Vaultwarden';
    view.application.primaryAction = { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' };
  }
  const preview: DiscoverInstallPreview = await page.evaluate(async () => (await fetch('/api/discover/apps/immich/install-preview', { method: 'POST' })).json());
  const release: Record<string, () => void> = {};
  const pending = Object.fromEntries(['immich', 'vaultwarden'].map(id => [id, new Promise<void>(resolve => { release[id] = resolve; })]));
  const responses: string[] = [];
  await page.route('**/api/discover/apps/*/install-preview', async route => {
    const id = route.request().url().split('/').at(-2)!;
    await pending[id];
    await route.fulfill({ json: { ...preview, sections: [{ id: 'create', title: 'Create', items: [{ label: `Verified ${id}`, tone: 'default' }] }] } });
    responses.push(id);
  });
  let installs = 0;
  await page.route('**/api/discover/apps/*/install', route => { installs++; return route.fulfill({ status: 409, json: {} }); });
  await page.goto('/discover');
  await page.getByRole('combobox', { name: 'Catalog', exact: true }).click();
  await page.getByRole('option', { name: 'All apps', exact: true }).click();
  await page.getByRole('button', { name: 'Select Immich', exact: true }).click();
  await page.getByRole('button', { name: 'Select Vaultwarden', exact: true }).click();
  const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
  release.immich();
  await expect.poll(() => responses.includes('immich')).toBe(true);
  await expect(controls.getByRole('button', { name: 'Install', exact: true })).toBeDisabled();
  await expect(controls).not.toContainText('Verified immich');
  release.vaultwarden();
  await expect(controls).toContainText('Verified vaultwarden');
  await expect(controls.getByRole('button', { name: 'Install', exact: true })).toBeEnabled();
  expect(installs).toBe(0);
});

test('local catalog and category filters keep an empty result usable without unrelated app actions', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 960 });
  const apps = await discoverFixture(page);
  apps.find(view => view.application.id === 'vaultwarden')!.app.review = { startupCheck: { architecture: 'AMD64', checkedOn: '2026-09-27' }, lastQualification: null };
  apps.find(view => view.application.id === 'immich')!.app.supportLevel = 'Experimental';
  await page.goto('/discover');
  const catalog = page.getByRole('combobox', { name: 'Catalog', exact: true });
  const rail = page.getByLabel('Selected Discover app', { exact: true });
  await expect(catalog).toContainText('Starter apps');
  await expect(page.getByText('No apps match this view.', { exact: true })).toBeVisible();
  await expect(rail).toHaveCount(0);
  await expect(page.getByText('Loading Discover', { exact: true })).toHaveCount(0);
  await catalog.click();
  await page.getByRole('option', { name: 'Startup tested', exact: true }).click();
  await page.getByRole('button', { name: /^Select Vaultwarden/ }).click();
  await rail.getByRole('button', { name: 'App details', exact: true }).click();
  await rail.getByRole('tab', { name: 'Details', exact: true }).click();
  await expect(rail).toContainText('AMD64 · 2026-09-27');
  await expect(rail).toContainText('Setup and recovery still need testing.');
  await rail.getByRole('button', { name: 'Close details', exact: true }).click();
  await expect(page.getByRole('button', { name: /^Select Vaultwarden/ })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Select Immich', exact: true })).toHaveCount(0);
  await catalog.click();
  await page.getByRole('option', { name: 'All apps', exact: true }).click();
  await page.getByRole('button', { name: 'Select Immich', exact: true }).click();
  await rail.getByRole('button', { name: 'App details', exact: true }).click();
  await expect(rail).toContainText('Experimental');
  await rail.getByRole('tab', { name: 'Details', exact: true }).click();
  await expect(rail).toContainText('Last qualification');
  await expect(rail).toContainText('None recorded');
  await rail.getByRole('button', { name: 'Close details', exact: true }).click();
  const category = page.getByRole('combobox', { name: 'Category', exact: true });
  await category.click();
  await page.getByRole('option', { name: 'Security', exact: true }).click();
  await expect(rail).toContainText('Vaultwarden');
  await catalog.click();
  await page.getByRole('option', { name: 'Starter apps', exact: true }).click();
  await expect(category).toContainText('Security');
  await expect(rail).toHaveCount(0);
  await catalog.click();
  await page.getByRole('option', { name: 'All apps', exact: true }).click();
  await page.getByRole('searchbox', { name: 'Search Discover apps' }).fill('no-matching-app');
  await expect(rail).toHaveCount(0);
  await page.getByRole('searchbox', { name: 'Search Discover apps' }).clear();
  await expect(rail).toContainText('Vaultwarden');
  // A deliberate deep link is independent of the default catalog filter.
  await page.goto('/discover?detail=immich');
  await expect(catalog).toContainText('Starter apps');
  await expect(rail).toContainText('Immich');
  await page.getByRole('button', { name: 'Advanced', exact: true }).click();
  await page.getByRole('link', { name: 'Storage', exact: true }).click();
  await expect(page.getByRole('tab', { name: 'Technical details', exact: true })).toBeVisible();
});

test('an empty server catalog keeps filters and refresh available', async ({ page }) => {
  await discoverFixture(page);
  await page.route('**/api/discover/apps', route => route.fulfill({ json: [] }));
  await page.goto('/discover');
  await expect(page.getByText('No apps match this view.', { exact: true })).toBeVisible();
  await expect(page.getByRole('combobox', { name: 'Catalog', exact: true })).toBeEnabled();
  await expect(page.getByRole('button', { name: 'Refresh', exact: true })).toBeEnabled();
  await expect(page.getByText('Loading Discover', { exact: true })).toHaveCount(0);
});

test('mobile Discover management links use the app ID, not its installation identity', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const apps = await discoverFixture(page);
  const app = apps.find((view) => view.application.relationship === 'managed')!.application;
  expect(app.appInstanceId).not.toBe(app.id);
  await page.goto(`/discover?detail=${app.id}`);
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('link', { name: 'View in My Apps', exact: true })).toHaveAttribute('href', '/apps?focus=managed%3Avaultwarden&panel=manage');
  await dialog.getByRole('link', { name: 'Manage in My Apps', exact: true }).click();
  await expect(page).toHaveURL(/\/apps\?focus=managed%3Avaultwarden&panel=manage$/);
  await expect(page.getByRole('tab', { name: 'Guide', exact: true })).toBeVisible();
});

for (const missingFromList of [false, true]) {
  test(`Discover follows ${missingFromList ? 'unlisted' : 'listed'} jobs through reload, completion and backup retry`, async ({ page }) => {
    await page.setViewportSize({ width: 1024, height: 960 });
    const apps = await discoverFixture(page);
    const app = apps.find((view) => view.application.relationship === 'managed')!.application;
    app.runtime!.backupProtection = 'backup_enabled_no_restore_point';
    const backup = app.availableActions.find((action) => action.id === 'backup')!;
    backup.disabled = true;
    backup.reason = 'The original Compose file is missing.';
    let completed = false;
    let listed = true;
    let detailRequests = 0;
    let catalogRequests = 0;
    let backupAttempts = 0;
    const job = () => ({ jobId: 'fixture-install', type: 'install_app', subjectId: app.id, status: completed ? 'succeeded' : 'running', currentStep: 'finish', steps: [], createdAt: '2025-01-15T12:00:00Z', updatedAt: '2025-01-15T12:00:00Z', error: null });
    let backupJob: ReturnType<typeof job> | null = null;
    await page.route('**/api/discover/apps', route => {
      catalogRequests++;
      return route.fulfill({ json: apps });
    });
    await page.route('**/api/jobs', (route) => route.fulfill({ json: [...(listed ? [job()] : []), ...(backupJob ? [backupJob] : [])] }));
    await page.route('**/api/jobs/fixture-install', (route) => {
      detailRequests++;
      return route.fulfill({ json: job() });
    });
    await page.route('**/api/backups/apps/*/run', route => {
      expect(new URL(route.request().url()).pathname).toBe(`/api/backups/apps/${app.id}/run`);
      backupAttempts++;
      backupJob = { ...job(), jobId: `fixture-backup-${backupAttempts}`, type: 'backup', status: backupAttempts === 1 ? 'failed' : 'running' };
      return route.fulfill({ json: backupJob });
    });
    await page.goto(`/discover?detail=${app.id}`);
    await expect(page.getByRole('heading', { name: 'Installing Vaultwarden', exact: true })).toBeVisible();
    await page.reload();
    await expect(page.getByRole('heading', { name: 'Installing Vaultwarden', exact: true })).toBeVisible();
    listed = !missingFromList;
    completed = true;
    await expect(page.getByRole('button', { name: 'Create first backup', exact: true })).toBeDisabled();
    expect(detailRequests > 0).toBe(missingFromList);
    backup.disabled = false;
    backup.reason = '';
    // Refresh the catalog without replacing the selected job or remounting the page.
    await page.getByRole('dialog').getByRole('button', { name: 'Close', exact: true }).click();
    await page.getByRole('button', { name: 'Refresh', exact: true }).click();
    await page.getByRole('combobox', { name: 'Catalog', exact: true }).click();
    await page.getByRole('option', { name: 'All apps', exact: true }).click();
    await page.getByRole('button', { name: `Select ${app.name}`, exact: true }).click();
    await expect(page.getByLabel('Selected Discover app', { exact: true })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Create first backup', exact: true })).toBeEnabled();
    await page.getByRole('button', { name: 'Create first backup', exact: true }).click();
    await page.getByRole('dialog', { name: 'Review backup' }).getByRole('button', { name: 'Start backup', exact: true }).click();
    await expect.poll(() => backupAttempts).toBe(1);
    await expect(page.getByRole('button', { name: 'Create first backup', exact: true })).toBeEnabled();
    await page.getByRole('button', { name: 'Create first backup', exact: true }).click();
    await page.getByRole('dialog', { name: 'Review backup' }).getByRole('button', { name: 'Start backup', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Creating backup', exact: true })).toBeDisabled();
    backupJob!.status = 'succeeded';
    await expect(page.getByRole('button', { name: 'Backup created', exact: true })).toBeVisible();
    expect(backupAttempts).toBe(2);
    expect(catalogRequests).toBeLessThan(20);
  });
}

for (const width of [390, 1024, 1440]) {
  test(`${width}px Discover follows the canonical recovery action`, async ({ page }) => {
    await page.setViewportSize({ width, height: 960 });
    await discoverFixture(page);
    await page.goto('/discover?detail=immich');
    await page.getByRole('link', { name: 'Recover app', exact: true }).first().click();
    await expect(page).toHaveURL(/\/apps\?review=immich$/);
    await expect(page.getByRole('dialog')).toContainText('Recover Immich');
  });

  test(`${width}px Discover only offers second-copy installation when explicitly allowed`, async ({ page }) => {
    await page.setViewportSize({ width, height: 960 });
    const apps = await discoverFixture(page);
    const app = apps.find((view) => view.application.id === 'immich')!.application;
    const requests: unknown[] = [];
    await page.route('**/api/discover/apps/immich/install', route => {
      requests.push(route.request().postDataJSON());
      return route.fulfill({ status: 409, json: { message: 'Existing resource changed; review it again.' } });
    });
    app.relationship = 'blocked';
    app.primaryAction = { id: 'review_existing', label: 'Review existing service', kind: 'route', href: '/apps?review=immich', method: null, disabled: false, reason: '' };
    for (const permission of ['absent', 'disabled', 'allowed']) {
      app.availableActions = permission === 'absent' ? [] : [{ id: 'install_copy', label: 'Install second copy', kind: 'install', href: '/api/discover/apps/immich/install', method: 'POST', disabled: permission === 'disabled', reason: '' }];
      await page.goto('/discover?detail=immich');
      const details = width < 1280 ? page.getByRole('dialog') : page.getByLabel('Discover app details');
      await expect(details).toBeVisible();
      const copy = details.getByRole('button', { name: 'Install second copy', exact: true });
      if (permission !== 'allowed') {
        await expect(copy).toHaveCount(0);
      } else {
        await copy.click();
        await expect(page.getByRole('dialog').filter({ hasText: 'Install a second copy?' })).toBeVisible();
        await page.getByRole('button', { name: 'Install second copy anyway', exact: true }).click();
        const wizard = page.getByRole('dialog', { name: 'Install Immich', exact: true });
        await expect(wizard).toBeVisible();
        await expect(wizard.getByRole('button', { name: 'Install app', exact: true })).toBeDisabled();
        await expect(wizard.getByRole('checkbox')).toBeEnabled();
        await wizard.getByRole('checkbox').check();
        await wizard.getByRole('button', { name: 'Install app', exact: true }).click();
        await expect.poll(() => requests.length).toBe(1);
        expect(requests[0]).toMatchObject({ duplicateAcknowledged: true });
        await expect(page.locator('[data-sonner-toast]')).toContainText('Existing resource changed');
      }
    }
  });
}

test('legacy reinstall URLs retain app navigation but cannot bypass install planning', async ({ page }) => {
  await page.setViewportSize({ width: 1024, height: 960 });
  await discoverFixture(page);
  let installs = 0;
  await page.route('**/api/discover/apps/*/install', route => { installs++; return route.fulfill({ status: 409, json: {} }); });
  for (const mode of ['reinstall', 'reset-reinstall']) {
    await page.goto(`/discover?app=vaultwarden&mode=${mode}`);
    await expect(page.getByRole('link', { name: 'View in My Apps', exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: /reinstall/i })).toHaveCount(0);
    await expect(page.getByText('Reinstall requested', { exact: true })).toHaveCount(0);
  }
  expect(installs).toBe(0);
});

test('a pending install request stays associated with its app when switching apps', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 960 });
  const apps = await discoverFixture(page);
  for (const view of apps) {
    view.application.relationship = 'available';
    view.application.primaryAction = { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' };
  }
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  let requests = 0;
  let secondRequests = 0;
  await page.route('**/api/discover/apps/vaultwarden/install', async route => {
    secondRequests++;
    await pending;
    await route.fulfill({ status: 409, json: { message: 'Please review storage.' } });
  });
  await page.route('**/api/discover/apps/immich/install', async route => {
    requests++;
    await pending;
    await route.fulfill({ status: 409, json: { message: 'Installation was not accepted.' } });
  });
  await page.goto('/discover');
  await page.getByRole('combobox', { name: 'Catalog', exact: true }).click();
  await page.getByRole('option', { name: 'All apps', exact: true }).click();
  await page.getByRole('button', { name: 'Select Immich', exact: true }).click();
  const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
  await controls.getByRole('button', { name: 'Install', exact: true }).click();
  await expect.poll(() => requests).toBe(1);
  await page.getByRole('button', { name: /^Select Vaultwarden/ }).click();
  const rail = page.getByLabel('Selected Discover app', { exact: true });
  await expect(rail.getByRole('button', { name: 'Install', exact: true })).toBeEnabled();
  await expect(rail.getByRole('button', { name: 'Installing...', exact: true })).toHaveCount(0);
  await rail.getByRole('button', { name: 'Install', exact: true }).click();
  await expect.poll(() => secondRequests).toBe(1);
  await page.getByRole('button', { name: 'Select Immich', exact: true }).click();
  await expect(rail.getByRole('button', { name: 'Installing...', exact: true })).toBeDisabled();
  release();
  await expect(rail.getByRole('button', { name: 'Install', exact: true })).toBeEnabled();
  expect(requests).toBe(1);
});

test('an inventory refresh revokes one-click installation even if the catalog still offers installation', async ({ page }) => {
  await page.clock.install();
  await page.setViewportSize({ width: 1440, height: 960 });
  const apps = await discoverFixture(page);
  const app = apps.find(view => view.app.id === 'immich')!;
  const original = app.application;
  app.application = {
    ...original, relationship: 'available', relationshipLabel: 'Available',
    primaryAction: { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' },
  };
  const catalog = structuredClone(apps);
  await page.route('**/api/discover/apps', route => route.fulfill({ json: catalog }));
  let installs = 0;
  await page.route('**/api/discover/apps/immich/install', route => {
    installs++;
    return route.fulfill({ status: 409, json: {} });
  });
  await page.goto('/discover?detail=immich');
  const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
  await expect(controls.getByRole('button', { name: 'Install', exact: true })).toBeEnabled();
  app.application = original;
  await page.clock.fastForward(11_000);
  await expect(controls).toBeHidden();
  await expect(page.getByRole('link', { name: 'Recover app' }).first()).toBeVisible();
  expect(installs).toBe(0);
});

test('incomplete inventory cannot expose stale catalog actions and Retry recovers', async ({ page }) => {
  const apps = await discoverFixture(page);
  const catalog = structuredClone(apps);
  await page.route('**/api/discover/apps', route => route.fulfill({ json: catalog }));
  const missing = apps.pop()!;
  await page.goto('/discover?detail=immich');
  await expect(page.getByRole('alert')).toContainText('App information is incomplete');
  await expect(page.getByRole('link', { name: 'Recover app' })).toHaveCount(0);
  apps.push(missing);
  await page.getByRole('button', { name: 'Retry', exact: true }).click();
  await expect(page.getByRole('link', { name: 'Recover app' }).first()).toBeVisible();
});

test('recovery success never launches the old observed address', async ({ page }) => {
  await discoverFixture(page);
  await page.route('**/api/app-recovery/immich/apply', route => route.fulfill({
    json: { jobId: 'recovered', type: 'recover_app', subjectId: 'immich', status: 'succeeded', steps: [] },
  }));
  await page.goto('/apps?review=immich');
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: 'Recover app', exact: true }).click();
  const finish = dialog.getByRole('button', { name: 'Return to My Apps' });
  await expect(finish).toBeVisible();
  await expect(dialog.getByRole('link', { name: 'Open Immich' })).toHaveCount(0);
  const refreshed = page.waitForRequest('**/api/application-state/refresh');
  await finish.click();
  await refreshed;
  await expect(page).toHaveURL(/\/apps$/);
  await expect(dialog).toBeHidden();
});

test('a server missing the plan ID keeps Install locked until a new preview succeeds', async ({ page }) => {
  const apps = await discoverFixture(page);
  const view = apps.find(item => item.application.id === 'immich')!;
  view.application.id = view.app.id = view.setupSchema.appId = 'homepage';
  view.application.name = view.app.name = 'Homepage';
  view.application.relationship = 'available';
  view.application.primaryAction = { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' };
  await mockCatalogInventory(page, apps);
  let updated = false;
  await page.route('**/api/discover/apps/homepage/install-preview', route => route.fulfill({
    json: { valid: true, blockingIssues: [], warnings: [], sections: [], ...(updated ? { planId: 'new-review' } : {}) },
  }));
  await page.goto('/discover?detail=homepage');
  const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
  const install = controls.getByRole('button', { name: 'Install', exact: true });
  await expect(install).toBeDisabled();
  await expect(controls).toContainText('Update Autark-OS on this server', { timeout: 3000 });
  updated = true;
  await controls.getByRole('button', { name: 'Retry plan' }).click();
  await expect(install).toBeEnabled();
});

test('a beta restriction never offers one-click installation or requests a plan', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 960 });
  const apps = await discoverFixture(page);
  const { application } = apps.find(item => item.application.id === 'immich')!;
  application.relationship = 'available';
  application.primaryAction = {
    id: 'unavailable', label: 'Not available in beta', kind: 'disabled', href: null,
    method: null, disabled: true, reason: 'Installation is unavailable in this beta.',
  };
  const requests: string[] = [];
  await page.route('**/api/discover/apps/immich/install*', route => {
    requests.push(route.request().url());
    return route.abort();
  });
  await page.goto('/discover?detail=immich');
  await expect(page.getByRole('button', { name: 'Not available in beta' })).toBeDisabled();
  await expect(page.getByRole('region', { name: 'Installation settings' })).toHaveCount(0);
  expect(requests).toEqual([]);
});

test('queue another app, keep independent progress across reload and cancel from Activity', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 960 });
  const apps = await discoverFixture(page);
  for (const { application } of apps) {
    if (application.id === 'vaultwarden') application.name = 'Vaultwarden';
    application.relationship = 'available';
    application.primaryAction = { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' };
  }
  const preview = await page.evaluate(async () => (await fetch('/api/discover/apps/immich/install-preview', { method: 'POST' })).json());
  const jobs: import('../src/types/jobs').AutarkOsJob[] = [];
  await page.route('**/api/jobs', route => route.fulfill({ json: jobs }));
  await page.route('**/api/discover/apps/*/install-preview', route =>
    route.fulfill({ json: { ...preview, planId: route.request().url().split('/').at(-2) } }));
  await page.route('**/api/discover/apps/*/install', route => {
    const appId = route.request().url().split('/').at(-2)!;
    expect(route.request().postDataJSON().planId).toBe(appId);
    const now = new Date().toISOString();
    const job = { jobId: appId + jobs.length, type: 'install_app', subjectId: appId,
      status: jobs.length ? 'queued' : 'running', steps: [], createdAt: now, updatedAt: now };
    jobs.push(job);
    return route.fulfill({ json: job });
  });
  await page.route('**/api/jobs/vaultwarden1/cancel', route => {
    jobs[1].status = 'cancelled';
    return route.fulfill({ json: jobs[1] });
  });
  const allApps = async () => {
    await page.getByRole('combobox', { name: 'Catalog', exact: true }).click();
    await page.getByRole('option', { name: 'All apps', exact: true }).click();
  };
  await page.goto('/discover');
  await allApps();
  const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
  await page.getByRole('button', { name: 'Select Immich', exact: true }).click();
  await controls.getByRole('button', { name: 'Install', exact: true }).click();
  await expect(controls).toContainText('Installing');
  await page.getByRole('button', { name: 'Select Vaultwarden', exact: true }).click();
  await controls.getByRole('button', { name: 'Add to queue' }).click();
  await expect(controls.getByRole('button', { name: 'Queued', exact: true })).toBeDisabled();
  await page.reload();
  await allApps();
  const card = (name: string) => page.getByRole('article').filter({ has: page.getByRole('button', { name: 'Select ' + name, exact: true }) });
  await expect(card('Immich')).toContainText('Installing');
  await expect(card('Vaultwarden')).toContainText('Queued');
  await page.getByRole('button', { name: /^Open activity:/ }).click();
  const activity = page.getByRole('dialog', { name: 'Activity', exact: true });
  await expect(activity.getByText('Install · immich')).toBeVisible();
  await activity.getByRole('button', { name: 'Cancel queued install for vaultwarden' }).click();
  await expect(activity.getByText('Install · vaultwarden')).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(card('Vaultwarden')).not.toContainText('Queued');
  await expect(card('Immich')).toContainText('Installing');
  expect(jobs.map(job => job.status)).toEqual(['running', 'cancelled']);
});

test('mobile retry from Activity requires a new install review', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const apps = await discoverFixture(page);
  const app = apps.find(view => view.application.id === 'immich')!.application;
  app.relationship = 'available';
  app.primaryAction = { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' };
  const now = new Date().toISOString();
  const failed = { jobId: 'failed-immich', type: 'install_app', status: 'failed', subjectId: 'immich',
    steps: [], createdAt: now, updatedAt: now, error: { code: 'job_failed', message: 'Storage changed', advancedDetails: {} } };
  await page.route('**/api/jobs', route => route.fulfill({ json: [failed] }));
  let approvals = 0;
  await page.route('**/api/discover/apps/immich/install', route => {
    approvals++;
    expect(route.request().postDataJSON().planId).toBeTruthy();
    return route.fulfill({ json: { ...failed, jobId: 'approved-again', status: 'queued', error: null } });
  });
  await page.goto('/home');
  await page.getByRole('button', { name: /^Open activity:/ }).click();
  await page.getByRole('tab', { name: 'History' }).click();
  await page.getByText('Install failed', { exact: true }).click();
  await page.getByRole('link', { name: 'Review and retry' }).click();
  const install = page.getByRole('region', { name: 'Installation settings' }).getByRole('button', { name: 'Install', exact: true });
  await expect(install).toBeEnabled();
  expect(approvals).toBe(0);
  await install.click();
  await expect.poll(() => approvals).toBe(1);
});

for (const [width, origin] of [[390, 'Community'], [1440, 'Community'], [390, 'Custom'], [1440, 'Custom']] as const) {
  test(`${width}px ${origin} install requires acknowledgement of the current permissions`, async ({ page }, testInfo) => {
    await page.setViewportSize({ width, height: 960 });
    const raw = readFileSync('../backend/src/test/resources/community/it-tools.json', 'utf8');
    const definition = JSON.parse(raw);
    if (origin === 'Custom') definition.id = 'custom-it-tools';
    const apps = await discoverFixture(page);
    const view = apps.find(item => item.application.id === 'immich')!;
    const { id, name, image, description, source, setup } = definition;
    Object.assign(view.application, { id, name, description, image: '', relationship: 'available', catalogAvailability: 'installable',
      primaryAction: { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' } });
    Object.assign(view.app, { id, name, image: '', description, plainLanguage: description, review: null,
      version: image.version, source: origin, sourceUrl: source, documentationUrl: setup, supportLevel: origin,
      supportSummary: origin + ' app. Use at your own risk. Follow the upstream setup guide and keep your own backups.',
      runtime: { image: 'docker.io/' + image.repository + '@' + image.digest, privileged: false, ports: ['18080:80'], volumes: [] } });
    view.policy = { changes: origin === 'Community' ? ['HTTP port changed from 8080 to 80.', 'No longer mounts state at /data.'] : [],
      source: origin === 'Custom' ? 'custom' : 'community', eligible: true, version: image.version, hostArchitecture: image.architectures[0],
      definitionDigest: createHash('sha256').update(raw).digest('hex'), verified: false, checkedOn: null, capabilities: { access: 'unknown', backup: 'unknown', restore: 'unknown', updates: 'deferred' },
      homeIntegration: 'unknown' };
    view.setupSchema = { appId: id, version: 1, inputs: [] };
    const preview: DiscoverInstallPreview = await page.evaluate(async () => (await fetch('/api/discover/apps/immich/install-preview', { method: 'POST' })).json());
    const requests: unknown[] = [];
    let staleListing = true;
    await page.route('**/api/discover/apps/' + id + '/install-preview', route => {
      const port = requests.length ? '18081' : '18080';
      const policy = staleListing ? { ...view.policy, definitionDigest: 'changed' } : view.policy;
      return route.fulfill({ json: { ...preview, policy, planId: 'review-' + port, sections: [],
        warnings: [{ fieldId: 'app', severity: 'warning', message: view.app.supportSummary }],
        technicalDetails: { technical: { ports: ['127.0.0.1:' + port + ':80'], volumes: [] } } } });
    });
    await page.route('**/api/discover/apps/' + id + '/install', route => {
      requests.push(route.request().postDataJSON());
      return route.fulfill({ status: 409, json: { code: 'install_plan_changed', message: 'Review the new permissions.' } });
    });
    await page.goto('/discover?detail=' + id);
    const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
    const accept = controls.getByRole('checkbox', { name: /accept the risks and permissions/ });
    const install = controls.getByRole('button', { name: 'Install', exact: true });
    await expect(controls).toContainText('Catalog permissions changed');
    await expect(install).toBeDisabled();
    await expect(accept).toHaveCount(0);
    staleListing = false;
    await controls.getByRole('button', { name: 'Retry plan' }).click();
    await expect(accept).toBeVisible();
    await expect(controls).toContainText('this ' + origin + ' install');
    if (origin === 'Community') {
      await expect(controls).toContainText('HTTP port changed from 8080 to 80.');
      await expect(controls).toContainText('No longer mounts state at /data.');
    }
    await expect(controls).toContainText(origin === 'Custom' ? 'You maintain this private recipe.' : 'Community catalog maintainers');
    await expect(controls).toContainText('Use at your own risk');
    await expect(controls).toContainText(image.version + ' · amd64');
    for (const label of ['Access', 'Backup', 'Restore', 'Home integration']) {
      await expect(controls.locator('dl > div').filter({ hasText: label }).locator('dd')).toHaveText('unknown');
    }
    await expect(controls.locator('dl > div').filter({ hasText: 'Updates' }).locator('dd')).toHaveText('deferred');
    await expect(controls.getByRole('link', { name: 'upstream setup guide' })).toHaveAttribute('href', setup);
    await expect(controls.getByRole('link', { name: source })).toHaveAttribute('href', source);
    await expect(page.getByText('Autark Verified')).toHaveCount(0);
    await expect(install).toBeDisabled();
    await controls.getByText('Source and permissions').click();
    await expect(controls.getByText(/Port · 127.0.0.1:18080:80/)).toBeVisible();
    await expect(controls).toContainText(image.digest);
    await controls.screenshot({ path: testInfo.outputPath('community-review.png') });
    await accept.focus();
    await page.keyboard.press('Space');
    await install.click();
    await expect.poll(() => requests).toEqual([{ planId: 'review-18080', communityAcknowledged: true, answers: {} }]);
    await expect(controls).toContainText('127.0.0.1:18081:80');
    await expect(accept).not.toBeChecked();
    await expect(install).toBeDisabled();
  });
}


test('Discover distinguishes a trusted offline copy, rejected updates and expired recipes', async ({ page }) => {
  await discoverFixture(page);
  let state = 'current';
  await page.route('**/api/discover/apps/catalog/status', route => route.fulfill({ json: {
    state, revision: 3, expiresAt: '2027-01-28T18:37:51Z', lastChecked: null,
  } }));
  for (const [value, expected] of [
    ['current', 'Signed revision 3.'],
    ['offline', 'Publisher unavailable. Using signed revision 3.'],
    ['rejected', 'Update rejected. Using signed revision 3.'],
    ['expired', 'New Community installs are paused.'],
  ]) {
    state = value;
    await page.goto('/discover');
    await expect(page.getByText('Community catalog ·', { exact: false })).toContainText(expected);
  }
});

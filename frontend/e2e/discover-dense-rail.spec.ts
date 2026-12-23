import { expect, test } from 'playwright/test';
import betaScope from '../../backend/src/main/resources/beta-scope.json' with { type: 'json' };
import type { DiscoverAppView } from '../src/types/discover';
import { expectNoHorizontalOverflow, installMockApi, mockCatalogInventory, stabilizePage } from './support/mockApi';

async function openDiscover(page: Parameters<typeof installMockApi>[0], viewport: { width: number; height: number }) {
  await installMockApi(page, 'ready');
  await page.setViewportSize(viewport);
  await page.goto('/discover', { waitUntil: 'domcontentloaded' });
  await stabilizePage(page);
  await page.getByRole('combobox', { name: 'Catalog', exact: true }).click();
  await page.getByRole('option', { name: 'All apps', exact: true }).click();
}

test('wide Discover keeps a selected app in the dense launcher detail rail', async ({ page }) => {
  await openDiscover(page, { width: 1440, height: 960 });

  const rail = page.getByLabel('Selected Discover app');
  await page.getByRole('button', { name: /^Select Vaultwarden/ }).click();
  await expect(rail).toContainText('Vaultwarden');
  await page.getByRole('button', { name: 'Filter app status' }).click();
  await page.getByRole('menuitemradio', { name: 'Installed' }).click();
  await expect(page.getByRole('button', { name: /^Select Vaultwarden/ })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Select Immich' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Filter app status' }).click();
  await page.getByRole('menuitemradio', { name: 'All statuses' }).click();
  await page.getByRole('button', { name: 'Select Immich' }).click();
  await expect(rail).toContainText('Immich');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(rail).toContainText('App details');
  await expectNoHorizontalOverflow(page);
  await page.screenshot({ path: 'test-results/discover-dense-rail-wide.png', fullPage: false });
  await page.getByRole('button', { name: 'App details' }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  const detailDrawer = page.getByLabel('Discover app details');
  await expect(detailDrawer).toBeVisible();
  await expect(detailDrawer.getByRole('tab', { name: 'Overview' })).toBeVisible();
  await expect(detailDrawer.getByRole('tab', { name: 'Details' })).toBeVisible();
  await rail.getByRole('heading', { name: 'Immich' }).click();
  await expect(detailDrawer).toHaveAttribute('aria-hidden', 'true');
  await page.getByRole('button', { name: 'App details' }).click();
  await expect(detailDrawer).toHaveAttribute('aria-hidden', 'false');
  await detailDrawer.getByRole('tab', { name: 'Details' }).click();
  await expect(detailDrawer).toContainText('App details');
  await detailDrawer.getByRole('button', { name: 'Advanced app info' }).click();
  await expect(detailDrawer).toHaveCSS('overflow-y', 'hidden');
  await expect.poll(() => detailDrawer.evaluate((element) => element.scrollHeight <= element.clientHeight)).toBe(true);
  await page.screenshot({ path: 'test-results/discover-app-drawer.png', fullPage: false });

  await detailDrawer.getByRole('tab', { name: 'Overview' }).click();
  await expect(detailDrawer.getByRole('button', { name: 'Install second copy' })).toHaveCount(0);
  await rail.getByRole('link', { name: 'Recover app' }).click();
  await expect(page.getByRole('dialog')).toContainText('Recover Immich');
});

test('narrow Discover opens the selected app in the full review sheet', async ({ page }) => {
  await openDiscover(page, { width: 390, height: 844 });

  await page.getByRole('button', { name: 'Select Immich' }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('Immich');
  await dialog.getByRole('tab', { name: 'Details' }).click();
  await expect(dialog).toContainText('Immich Team');
  await expect(dialog).toContainText('Last qualification');
  await dialog.getByRole('button', { name: 'Advanced app info' }).press('Enter');
  await expect(dialog.getByText('Requirements', { exact: true })).toBeVisible();
  await expectNoHorizontalOverflow(page);
});

for (const width of [1440, 1024, 390]) {
  test(`${width}px expanded catalog scrolls to its last app`, async ({ page }) => {
    await installMockApi(page, 'ready');
    await page.setViewportSize({ width, height: 800 });
    await page.goto('/home');
    const [template]: DiscoverAppView[] = await page.evaluate(async () => (await fetch('/api/discover/apps')).json());
    const apps = betaScope.apps.map(({ id, label }) => ({
      ...template,
      app: { ...template.app, id, name: label },
      application: { ...template.application, id, name: label },
      setupSchema: { ...template.setupSchema, appId: id },
    }));
    await mockCatalogInventory(page, apps);
    await page.route('**/api/discover/apps', route => route.fulfill({ json: apps }));
    await page.goto('/discover');
    await page.getByRole('combobox', { name: 'Catalog', exact: true }).click();
    await page.getByRole('option', { name: 'All apps', exact: true }).click();
    const catalog = page.getByLabel('Discover app catalog', { exact: true });
    const cards = catalog.getByRole('button', { name: /^Select / });
    await expect(cards).toHaveCount(apps.length);
    await expect(cards.last()).not.toBeInViewport();
    await cards.first().hover();
    await page.mouse.wheel(0, 10000);
    await expect(cards.last()).toBeInViewport();
    if (width >= 1024) {
      await cards.last().focus();
      await page.keyboard.press('Home');
      await expect(cards.first()).toBeInViewport();
      await page.keyboard.press('End');
      await expect(cards.last()).toBeInViewport();
      await expect(page.getByRole('searchbox', { name: 'Search Discover apps' })).toBeInViewport();
    }
    await cards.last().click();
    const details = width >= 1280 ? page.getByLabel('Selected Discover app') : page.getByRole('dialog');
    await expect(details).toContainText('Wiki.js');
    await expectNoHorizontalOverflow(page);
  });
}

for (const width of [390, 1440]) {
  test(`${width}px Install uses the checked access and backup choices in one click`, async ({ page }) => {
    await installMockApi(page, 'idle');
    await page.setViewportSize({ width, height: 844 });
    await page.goto('/home');
    const apps: DiscoverAppView[] = await page.evaluate(async () => (await fetch('/api/discover/apps')).json());
    const view = apps.find(item => item.application.id === 'immich')!;
    view.application.relationship = 'available';
    view.application.primaryAction = { id: 'review_setup', label: 'Review setup', kind: 'route', href: '/discover?app=immich', method: null, disabled: false, reason: '' };
    function choice(id: string, label: string, values: string[][]) {
      return {
        id, label, type: 'choice', tier: 'recommended', required: true, defaultValue: values[0][0], help: '', showWhen: {},
        options: values.map(([value, name], index) => ({ value, label: name, description: '', recommended: !index, advanced: false })),
      };
    }
    view.setupSchema.inputs = [
      choice('accessMode', 'Access', [['private_lan', 'Private + home network'], ['local_only', 'This server only']]),
      choice('backupPolicy', 'Backups', [['enabled_first_checkpoint', 'Include in routine backups and recommend a first restore point'], ['disabled', 'Exclude from routine backups']]),
    ];
    await mockCatalogInventory(page, apps);
    await page.route('**/api/discover/apps', route => route.fulfill({ json: apps }));
    await page.route('**/api/discover/apps/immich/install-preview', route => {
      const { accessMode, backupPolicy } = route.request().postDataJSON().answers;
      const warnings = backupPolicy === 'disabled' ? [{ fieldId: 'backupPolicy', severity: 'warning', message: 'Manual backups remain available.' }] : [];
      return route.fulfill({ json: { valid: true, planId: accessMode + '-' + backupPolicy, sections: [], blockingIssues: [], warnings } });
    });
    const installs: unknown[] = [];
    await page.route('**/api/discover/apps/immich/install', route => {
      installs.push(route.request().postDataJSON());
      return route.fulfill({ json: { jobId: 'one-click', type: 'install_app', subjectId: 'immich', status: 'running', steps: [], createdAt: '2025-01-15T12:00:00Z', updatedAt: '2025-01-15T12:00:00Z' } });
    });
    await page.goto('/discover?detail=immich');
    const controls = page.getByRole('region', { name: 'Installation settings' });
    await expect(controls).toContainText('Private + home network');
    await expect(controls).toContainText('Managed storage');
    await controls.getByRole('button', { name: 'Customize' }).click();
    const settings = page.getByRole('dialog', { name: 'Configure Immich' });
    await settings.getByRole('combobox', { name: 'Access' }).click();
    await page.getByRole('option', { name: 'This server only' }).click();
    await settings.getByRole('combobox', { name: 'Backups' }).click();
    await page.getByRole('option', { name: 'Exclude from routine backups' }).click();
    await settings.getByRole('button', { name: 'Save settings' }).click();
    await expect(controls).toContainText('This server only');
    await expect(controls).toContainText('Manual backups remain available.');
    await expectNoHorizontalOverflow(page);
    expect(installs).toEqual([]);
    await controls.getByRole('button', { name: 'Install', exact: true }).click();
    await expect(controls).toContainText('Follow progress in Activity');
    expect(installs).toEqual([{ planId: 'local_only-disabled', answers: { accessMode: 'local_only', backupPolicy: 'disabled' } }]);
  });
}

for (const width of [390, 1440]) {
  test(`${width}px activity search and source filtering retain ownership and disclose elevated access`, async ({ page }) => {
    await page.setViewportSize({ width, height: 915 });
    await installMockApi(page, 'idle');
    await page.goto('/home');
    const apps: DiscoverAppView[] = await page.evaluate(async () => (await fetch('/api/discover/apps')).json());
    const found = apps.find(view => view.application.id === 'immich')!;
    apps[0].app.runtime = { image: 'vaultwarden/server:latest' };
    found.app.source = 'Docker Hub';
    found.app.usage.headline = 'Organize memories';
    found.app.runtime = { image: 'ghcr.io/example/photos:1', privileged: false, network: 'host', volumes: ['/var/run/docker.sock:/var/run/docker.sock'] };
    await page.route('**/api/discover/apps', route => route.fulfill({ json: apps }));
    await page.goto('/discover');
    await page.getByRole('combobox', { name: 'Catalog' }).click();
    await page.getByRole('option', { name: 'All apps' }).click();
    await page.getByRole('combobox', { name: 'Source' }).click();
    await page.getByRole('option', { name: 'Download · ghcr.io', exact: true }).click();
    await expect(page.getByRole('button', { name: /^Select Vaultwarden/ })).toHaveCount(0);
    await page.getByRole('combobox', { name: 'Source' }).click();
    await page.getByRole('option', { name: 'Docker Hub', exact: true }).click();
    await expect(page.getByRole('button', { name: /^Select Vaultwarden/ })).toHaveCount(0);
    const search = page.getByRole('searchbox', { name: 'Search Discover apps' });
    await search.fill('organize photos');
    await page.getByRole('button', { name: 'Select Immich', exact: true }).click();
    if (width === 1440) await page.getByRole('button', { name: 'App details', exact: true }).click();
    await page.getByRole('tab', { name: 'Details', exact: true }).click();
    await expect(page.getByText(/Can control Docker/)).toBeVisible();
    await expect(page.getByText(/Shares the server’s network/)).toBeVisible();
    await page.getByText('Source and permissions', { exact: true }).press('Enter');
    await expect(page.getByText('Source · Docker Hub', { exact: true })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Install', exact: true })).toHaveCount(0);
    await expectNoHorizontalOverflow(page);
  });
}

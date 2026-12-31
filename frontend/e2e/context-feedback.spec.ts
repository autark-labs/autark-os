import { expect, test } from 'playwright/test';
import type { DiscoverAppView } from '../src/types/discover';
import { expectNoHorizontalOverflow, installMockApi, mockCatalogInventory } from './support/mockApi';

for (const width of [320, 390, 640, 768, 1024, 1280, 1440]) {
  test(`${width}px page headers keep internal rows together without clipping`, async ({ page }) => {
    await page.setViewportSize({ width, height: 720 });
    await installMockApi(page, 'ready');
    for (const collapsed of width >= 1024 ? [false, true] : [false]) {
      for (const [route, title, metrics] of [
        ['/apps', 'My Apps', ['Managed apps', 'Needs review']],
        ['/access', 'Access', []],
        ['/backups', 'Backups', ['This server']],
        ['/storage', 'Storage', ['Used', 'Free']],
        ['/activity', 'Activity Log', []],
        ['/diagnostics', 'Diagnostics', []],
      ] as const) {
        await page.goto(route);
        const heading = page.getByRole('heading', { name: title, exact: true });
        await expect(heading).toBeVisible();
        if (collapsed && await page.getByRole('button', { name: 'Collapse sidebar', exact: true }).count()) {
          await page.getByRole('button', { name: 'Collapse sidebar', exact: true }).click();
          await page.getByRole('main').first().evaluate(async main => {
            await Promise.all(main.parentElement!.getAnimations().map(animation => animation.finished));
          });
        }
        const header = heading.locator('xpath=ancestor::header');
        const bounds = (await header.boundingBox())!;
        for (const element of [heading, ...await header.getByRole('button').all(), ...metrics.map(label => header.getByText(label, { exact: true }))]) {
          const box = (await element.boundingBox())!;
          expect(box.x).toBeGreaterThanOrEqual(bounds.x);
          expect(box.x + box.width).toBeLessThanOrEqual(bounds.x + bounds.width);
          expect(box.y + box.height).toBeLessThanOrEqual(bounds.y + bounds.height);
          expect(await element.evaluate(el => el.scrollWidth <= el.clientWidth + 1)).toBe(true);
        }
        if (metrics.length === 2) {
          const first = (await header.getByText(metrics[0], { exact: true }).boundingBox())!;
          const second = (await header.getByText(metrics[1], { exact: true }).boundingBox())!;
          expect(second.y).toBe(first.y);
          expect(second.x).toBeGreaterThan(first.x + first.width);
        }
        if (route === '/access') {
          const refresh = (await header.getByRole('button', { name: 'Refresh', exact: true }).boundingBox())!;
          const status = (await header.getByRole('button', { name: /Tailscale|Enable private access/ }).boundingBox())!;
          expect(refresh.y).toBeLessThan(status.y + status.height);
          expect(status.y).toBeLessThan(refresh.y + refresh.height);
        }
        await expectNoHorizontalOverflow(page);
      }
    }
  });
}

for (const width of [320, 390, 1024, 1440]) {
  test(`${width}px ambiguous-link disclosure leaves the matrix stable and never deletes`, async ({ page }) => {
    await page.setViewportSize({ width, height: 960 });
    await installMockApi(page, 'idle');
    let deleted = false;
    await page.route('**/api/network/private-access/reconciliation', route => route.fulfill({ json: {
      status: 'needs_attention', apps: [], checkedAt: '2025-01-15T12:00:00Z',
      staleMappings: deleted ? [] : [{ id: 'stale-12078', servePort: 12078, endpoint: 'https://fixture.ts.net:12078', target: 'http://127.0.0.1:3003', detail: 'Ownership is unknown. This mapping remains unchanged.' }],
    } }));
    await page.route('**/api/network/private-access/stale/12078', route => {
      expect(route.request().method()).toBe('DELETE');
      deleted = true;
      return route.fulfill({ json: { ok: true, message: 'Removed' } });
    });
    await page.goto('/access');
    const lane = page.getByRole('region', { name: 'Home network' });
    await expect(lane).toBeVisible();
    const before = await lane.boundingBox();
    await page.getByRole('tab', { name: /^Issues/ }).click();
    await expect(page.getByText(/Ownership is unknown/)).toBeVisible();
    await expect(page.getByText(/https:\/\/fixture.ts.net:12078/)).toBeVisible();
    await expect(page.getByRole('dialog')).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Remove stale link' })).toHaveCount(0);
    await expectNoHorizontalOverflow(page);
    await page.getByRole('tab', { name: 'Apps', exact: true }).click();
    await expect(lane).toBeVisible();
    expect(await lane.boundingBox()).toEqual(before);
    expect(deleted).toBe(false);
    await expectNoHorizontalOverflow(page);
  });

  test(`${width}px recovery remains retrievable without a page banner`, async ({ page }) => {
    await page.setViewportSize({ width, height: 960 });
    await installMockApi(page, 'idle');
    await page.goto('/apps');
    const chip = page.getByRole('button', { name: '1 to recover', exact: true });
    await chip.click();
    await expect(page.getByRole('link', { name: 'Review Immich', exact: true })).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(chip).toBeFocused();
    await chip.click();
    await page.getByRole('link', { name: 'Review Immich', exact: true }).click();
    await expect(page).toHaveURL(/\/apps\?review=immich/);
    await expect(page.getByRole('dialog', { name: 'Recover Immich', exact: true })).toBeVisible();
    await expectNoHorizontalOverflow(page);
  });
}

test('failed Access action has one result, not a false page-load error or layout shift', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 960 });
  await installMockApi(page, 'idle');
  await page.route('**/api/jobs', route => route.fulfill({ json: [] }));
  await page.route('**/project-example/access-preview', route => route.fulfill({ json: { id: 'review', address: 'http://192.168.1.7:18080', manageYaml: false } }));
  await page.route('**/project-example/redeploy', route => route.fulfill({ status: 500, json: { message: 'Fixture access change failed.' } }));
  await page.goto('/access');
  const service = page.getByRole('button', { name: 'Change access for Vaultwarden' });
  await service.click();
  await page.getByRole('button', { name: 'Home network', exact: true }).click();
  await page.getByRole('button', { name: 'Apply change' }).click();
  await expect(page.getByText('Fixture access change failed.', { exact: true })).toHaveCount(1);
  await page.getByRole('button', { name: 'Cancel', exact: true }).click();
  await expect(service).toBeFocused();
  await expect(page.getByRole('region', { name: 'Tailscale' }).getByRole('article')).toBeVisible();
});

test('Discover initial ownership failure is unavailable, not an endless catalog spinner', async ({ page }) => {
  await installMockApi(page, 'app-state-unavailable');
  await page.goto('/discover');
  await expect(page.getByText('Discover catalog could not load', { exact: true })).toBeVisible();
  await expect(page.getByText('Loading Discover', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Retry', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Discover', exact: true })).toBeVisible();
});

test('Activity initial partial failure does not claim an empty event history', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route('**/api/activity?**', route => route.fulfill({ status: 503, json: { message: 'Activity offline' } }));
  await page.goto('/activity');
  await expect(page.getByText('History is unavailable', { exact: true })).toBeVisible();
  await expect(page.getByText(/No events/)).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Try again', exact: true })).toBeVisible();
});

test('failed diagnostics export reports the action failure without displacing Activity', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route('**/api/monitoring/diagnostics**', route => route.fulfill({ status: 503, json: { message: 'Export unavailable' } }));
  await page.goto('/activity');
  const button = page.getByRole('button', { name: 'Export redacted metrics', exact: true });
  await expect(button).toBeVisible();
  const before = await button.boundingBox();
  await button.click();
  await expect(page.locator('[data-sonner-toast]')).toContainText('Monitoring diagnostics could not be exported');
  expect(await button.boundingBox()).toEqual(before);
  await expect(page.getByText('Monitoring data could not refresh', { exact: true })).toHaveCount(0);
});

test('lost Discover job progress is not reported as a failed install and can be retried', async ({ page }) => {
  await installMockApi(page, 'idle');
  const job = { jobId: 'progress-test', type: 'install_app', subjectId: 'immich', status: 'running', steps: [], createdAt: '2025-01-15T12:00:00Z', updatedAt: '2025-01-15T12:00:00Z' };
  let offline = false;
  let loaded = false;
  await page.route('**/api/jobs', route => {
    loaded = true;
    return route.fulfill(offline
      ? { status: 503, json: { message: 'Progress offline' } } : { json: [job] });
  });
  await page.goto('/discover');
  await expect.poll(() => loaded).toBe(true);
  offline = true;
  const chip = page.getByRole('button', { name: 'Refresh paused', exact: true });
  await chip.click();
  await expect(page.getByRole('dialog', { name: 'Current status', exact: true })).toContainText('This does not mean the operation failed');
  await expect(page.getByText('Install failed', { exact: true })).toHaveCount(0);
  offline = false;
  await page.getByRole('button', { name: 'Try again', exact: true }).click();
  await expect(chip).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Discover', exact: true })).toBeVisible();
});

test('an already-failed install response still gets global feedback without a result banner', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 960 });
  await installMockApi(page, 'idle');
  await page.clock.install();
  await page.goto('/home');
  const apps: DiscoverAppView[] = await page.evaluate(async () => (await fetch('/api/discover/apps')).json());
  const app = apps.find(view => view.application.id === 'immich')!.application;
  app.relationship = 'available';
  app.primaryAction = { id: 'review_setup', label: 'Review install', kind: 'install', href: null, method: null, disabled: false, reason: '' };
  let catalogRequests = 0;
  await mockCatalogInventory(page, apps);
  await page.route('**/api/discover/apps', route => { catalogRequests++; return route.fulfill({ json: apps }); });
  await page.route('**/api/discover/apps/immich/install', route => route.fulfill({ json: {
    jobId: 'failed-install', type: 'install_app', subjectId: 'immich', status: 'failed', steps: [],
    createdAt: '2025-01-15T12:00:00Z', updatedAt: '2025-01-15T12:00:00Z',
    error: { code: 'fixture', message: 'The selected port is already in use.', details: {} },
  } }));
  await page.goto('/discover?detail=immich');
  const controls = page.getByRole('region', { name: 'Installation settings', exact: true });
  const install = controls.getByRole('button', { name: 'Install', exact: true });
  await expect(install).toBeEnabled();
  const beforePoll = catalogRequests;
  await page.clock.fastForward(31_000);
  await expect.poll(() => catalogRequests).toBeGreaterThan(beforePoll);
  await expect(install).toBeEnabled();
  await install.click();
  await expect(page.locator('[data-sonner-toast]')).toContainText('The selected port is already in use.');
  await expect(page.getByRole('button', { name: 'Dismiss install result', exact: true })).toHaveCount(0);
});

test('Settings save failure preserves the draft and workspace dimensions', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/settings');
  const settings = page.getByRole('dialog', { name: 'Autark-OS settings', exact: true });
  const name = settings.getByRole('textbox', { name: /^Device name/ });
  await name.fill('Keep these edits');
  const workspace = settings.getByRole('region', { name: 'Settings workspace' });
  const before = await workspace.boundingBox();
  let offline = true;
  await page.route('**/api/system/settings', route => offline && route.request().method() === 'PUT'
    ? route.fulfill({ status: 503, json: { message: 'Settings write failed.' } }) : route.fallback());
  await settings.getByRole('button', { name: 'Save changes', exact: true }).click();
  await expect(settings.getByRole('button', { name: 'Save failed', exact: true })).toBeVisible();
  await expect(name).toHaveValue('Keep these edits');
  expect(await workspace.boundingBox()).toEqual(before);
  await settings.getByRole('button', { name: 'Save failed', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Settings / Current status' })).toContainText('Your edits are still here');
  await page.keyboard.press('Escape');
  offline = false;
  await page.locator('[data-sonner-toast] [data-close-button]').click();
  await expect(settings.getByRole('button', { name: 'Save failed', exact: true })).toBeVisible();
  await settings.getByRole('button', { name: 'Save changes', exact: true }).click();
  await expect(settings.getByRole('button', { name: 'Saved', exact: true })).toBeVisible();
});

import { expect, test } from 'playwright/test';
import { expectNoHorizontalOverflow, installMockApi } from './support/mockApi';

const target = { id: 'maple', label: 'Maple SSD', free: 20e9, reason: '' };
const status = { current: 'System drive', connected: true, free: 10e9, previous: null,
  choices: [target, { id: 'river', label: 'River', free: 50e9, reason: 'Keep this drive separate for backups.' }],
  backup: 'River' };

test('Storage reports the Docker volume drive and opens the right Compose app', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await installMockApi(page, 'idle');
  await page.goto('/storage');
  const report = await page.evaluate(async () => (await fetch('/api/system/storage')).json());
  report.dockerDisk = { label: 'Docker volume drive', path: '/docker/volumes', totalBytes: 8000, usedBytes: 6000, usableBytes: 2000, usedPercent: 75 };
  report.apps = [{ appName: 'Homebox', appId: 'project-1', status: 'Running', usedBytes: 1024, volumes: ['inventory'], trend: [], sevenDayGrowthBytes: 0 }];
  await page.route('**/api/system/storage', route => route.fulfill({ json: report }));
  await page.reload();
  await expect(page.getByText('2.0 KB free on drive')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Change app drive' })).toHaveCount(0);
  await page.getByRole('button', { name: /Homebox/ }).click();
  await expect(page.getByText('inventory', { exact: true })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Manage in My Apps' })).toHaveAttribute('href', '/apps?focus=project-1');
  await expectNoHorizontalOverflow(page);
});

test('Setup explains Docker storage and makes no drive changes', async ({ page }) => {
  await installMockApi(page, 'onboarding');
  let changes = 0;
  await page.route('**/api/system/app-drive', route => route.fulfill({ json: status }));
  await page.route('**/api/system/app-drive/setup', route => {
    changes++;
    return route.fulfill({ json: status });
  });
  await page.goto('/setup');
  const server = await page.evaluate(async () => (await fetch('/api/system/onboarding')).json());
  await page.route('**/api/system/onboarding', route => {
    if (route.request().method() === 'PUT') Object.assign(server, route.request().postDataJSON());
    return route.fulfill({ json: server });
  });
  await expect(page.getByText(/Docker stores saved folders/)).toBeVisible();
  await expect(page.getByText('Choose another drive')).toHaveCount(0);
  await page.getByRole('button', { name: 'Review setup', exact: true }).click();
  await expect(page.getByText('Docker storage on this server', { exact: true })).toBeVisible();
  expect(changes).toBe(0);
});

test('an owner can reconnect the app drive before finishing setup', async ({ page }) => {
  await installMockApi(page, 'onboarding');
  let connected = false;
  await page.route('**/api/system/app-drive', route => route.fulfill({ json: { ...status, connected } }));
  await page.route('**/api/system/app-drive/reconnect', route => {
    connected = true;
    return route.fulfill({ json: status });
  });
  await page.goto('/setup');
  await page.getByRole('button', { name: 'Check reconnected drive' }).click();
  await expect(page.getByRole('button', { name: 'Review setup', exact: true })).toBeEnabled();
});

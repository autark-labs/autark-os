import { expect, test } from 'playwright/test';
import { applicationForProject, installMockApi } from './support/mockApi';

const app = applicationForProject({
  id: 'project-photos', name: 'My Photos', template: 'immich', status: 'Running',
  services: ['photos'], images: ['immich'], volumes: ['photos'], port: 18080, address: '192.168.1.2',
});
const updatedAt = new Date().toISOString();

test.beforeEach(async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route('**/api/application-state*', route => route.fulfill({ json: { applications: [app], updatedAt } }));
});

test('a blocked registration keeps its template without offering another install or claiming a fresh server', async ({ page }) => {
  const blocked = { ...app, relationship: 'blocked', catalogAppId: 'immich', relationshipLabel: 'Ownership unverified',
    project: null, runtime: null, evidence: null, availableActions: [] };
  await page.route('**/api/application-state*', route => route.fulfill({ json: { applications: [blocked], updatedAt } }));
  await page.goto('/home');
  await expect(page.getByText('1 installation needs review')).toBeVisible();
  await expect(page.getByText('No apps installed yet')).toHaveCount(0);
  await page.goto('/discover?app=immich');
  await expect(page.getByRole('link', { name: 'Review Immich' }).first()).toBeVisible();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.getByRole('link', { name: 'Review Immich' }).first().click();
  await expect(page).toHaveURL(/apps\?review=project-photos/);
  await expect(page.getByText('My Photos · Ownership unverified')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Review in Diagnostics' })).toHaveAttribute('href', '/diagnostics');
  await expect(page.getByText('No apps installed yet')).toHaveCount(0);
});

test('a complete backup locks app actions even before the next snapshot', async ({ page }) => {
  await page.route('**/api/jobs', route => route.fulfill({ json: [{ jobId: 'complete', subjectId: 'autark-all-projects',
    type: 'backup', steps: [{ id: 'complete-backup', label: 'Back up all apps', status: 'running' }],
    status: 'running', createdAt: updatedAt, updatedAt }] }));
  await page.goto('/apps');
  await expect(page.getByText('Creating backup', { exact: true }).first()).toBeVisible();
  await expect(page.locator('a[href="http://192.168.1.2:18080"]')).toHaveCount(0);
  await page.goto('/access');
  const card = page.getByRole('article', { name: 'My Photos' });
  await expect(card).toContainText('Updating');
  await expect(card).not.toHaveAttribute('draggable', 'true');
});

test('Activity reads the same live project usage as My Apps', async ({ page }) => {
  await page.route('**/api/discover/projects/usage', route => route.fulfill({ json: {
    [app.id]: { cpuPercent: 12, memoryBytes: 500000000 },
  } }));
  await page.goto('/activity');
  await page.getByRole('tab', { name: 'System metrics' }).click();
  await expect(page.getByText('Latest confirmed samples')).toBeVisible();
  await expect(page.getByText('No app resource samples')).toHaveCount(0);
});

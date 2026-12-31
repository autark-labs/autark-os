import { expect, test } from 'playwright/test';
import { installMockApi } from './support/mockApi';

const template = { id: 'photos', name: 'Photos', category: 'Media', description: 'Organize pictures.', web: 'web', fields: [] };
const yaml = 'services:\n  web:\n    image: example/photos\n';
const plan = { name: template.name, images: ['example/photos'], volumes: ['data'], secrets: [], port: 18080, address: '127.0.0.1', yaml };
const review = { id: 'local', changes: [], plan, editableYaml: yaml };

test.beforeEach(async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
});

test('failed access review prevents installing the previous plan until a new review succeeds', async ({ page }) => {
  let retry = false;
  await page.route('**/api/discover/projects/preview', route => {
    if (!route.request().postDataJSON().lan) return route.fulfill({ json: review });
    if (!retry) return route.fulfill({ status: 409, json: { message: 'Home network unavailable.' } });
    return route.fulfill({ json: { ...review, id: 'lan', plan: { ...plan, address: '192.168.1.20' } } });
  });
  const approvals: string[] = [];
  await page.route('**/api/discover/projects/install', route => {
    approvals.push(route.request().postDataJSON().reviewId);
    return route.fulfill({ status: 409, json: { message: 'The selected port is already in use.' } });
  });
  await page.goto('/discover?app=photos');
  await page.getByRole('radio', { name: /Home network/ }).click();
  const submit = page.getByRole('button', { name: 'Install', exact: true });
  await expect(page.getByText('Home network unavailable.')).toBeVisible();
  await expect(submit).toBeDisabled();
  expect(approvals).toEqual([]);
  retry = true;
  await page.getByRole('radio', { name: /Home network/ }).click();
  await expect(submit).toBeEnabled();
  await submit.click();
  await expect(page.getByText('The selected port is already in use.')).toBeVisible();
  expect(approvals).toEqual(['lan']);
});

test('a complete restore blocks approval even on a direct Discover link', async ({ page }) => {
  const now = new Date().toISOString();
  await page.route('**/api/jobs', route => route.fulfill({ json: [{ jobId: 'all', subjectId: 'autark-all-projects',
    type: 'backup_restore', status: 'running', steps: [], createdAt: now, updatedAt: now }] }));
  await page.route('**/api/discover/projects/preview', route => route.fulfill({ json: review }));
  await page.goto('/discover?app=photos');
  await expect(page.getByRole('button', { name: 'Install', exact: true })).toBeDisabled();
});

test('catalog search stays usable through empty results without requesting another catalog', async ({ page }) => {
  const calls: string[] = [];
  page.on('request', request => { if (request.url().includes('/api/discover/')) calls.push(request.url()); });
  await page.goto('/discover');
  const entry = page.getByRole('button', { name: 'Set up Photos' });
  await expect(entry).toBeVisible();
  await page.getByRole('searchbox').fill('unknown');
  await expect(page.getByText(/No matching apps/)).toBeVisible();
  await page.getByRole('searchbox').fill('pictures');
  await expect(entry).toBeVisible();
  expect(calls.map(url => new URL(url).pathname)).toEqual(['/api/discover/projects']);
});

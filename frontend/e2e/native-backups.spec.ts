import { expect, test, type Page } from 'playwright/test';
import { installMockApi } from './support/mockApi';

async function setup(page: Page) {
  await installMockApi(page, 'idle');
  const projects = ['Vaultwarden', 'Homebox', 'Mealie', 'Jellyfin'].map((name, i) => ({
    name, id: 'project-' + i, template: name.toLowerCase(), status: i === 2 ? 'Stopped' : 'Running',
    services: ['web'], images: ['example/web'], volumes: ['data'], address: '127.0.0.1', port: 18080 + i,
  }));
  const copies = Array.from({ length: 31 }, (_, i) => ({
    id: 'copy-' + i, projectId: i === 30 ? 'project-old' : 'project-0', name: i === 30 ? 'Removed' : 'Vaultwarden',
    created: new Date(2026, 0, i + 1, 15, 30).toISOString(), bytes: 100000 * (i + 1),
  }));
  const requests: { method: string; url: string; body: unknown }[] = [];
  await page.route('**/api/discover/projects', route => route.fulfill({ json: projects.map(app => ({ ...app, id: app.template })) }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: { updatedAt: new Date().toISOString(), applications: [], projects } }));
  await page.route('**/api/backups', route => route.fulfill({ json: [...copies].reverse() }));
  await page.route('**/api/backups/**', route => {
    const request = route.request();
    const url = request.url().split('/api/backups/')[1];
    requests.push({ url, method: request.method(), body: request.postDataJSON() });
    if (url.startsWith('projects/')) {
      const app = projects.find(project => project.id === url.slice(9))!;
      copies.push({ id: 'copy-' + copies.length, projectId: app.id, name: app.name, bytes: 999, created: new Date().toISOString() });
    }
    if (request.method() === 'DELETE') copies.splice(copies.findIndex(copy => url.startsWith(copy.id + '?')), 1);
    return route.fulfill({ json: {
      jobId: 'job-' + requests.length, type: url.endsWith('/restore') ? 'backup_restore' : 'backup',
      subjectId: 'project-0', status: 'succeeded', steps: [{ id: request.method() === 'DELETE' ? 'delete-backup' : 'backup' }],
      updatedAt: new Date().toISOString(), createdAt: new Date().toISOString(),
    } });
  });
  return requests;
}

test('native app history survives repeated backups and supports both restore targets and single-copy deletion', async ({ page }) => {
  const requests = await setup(page);
  await page.goto('/backups?app=project-0');
  const rows = page.locator('.backup-item');
  await expect(rows).toHaveCount(30);
  await expect(rows.first()).toContainText('Latest');
  await expect(rows.last()).toContainText('Earlier');
  const dialog = page.getByRole('dialog');
  for (const count of [31, 32]) {
    await page.getByRole('button', { name: 'Back up now' }).click();
    await expect(dialog).toContainText('restart it automatically');
    await expect(dialog.locator('input')).toHaveCount(0);
    await dialog.getByRole('button', { name: 'Back up', exact: true }).click();
    await expect(rows).toHaveCount(count);
  }
  await page.getByRole('button', { name: 'Grid view' }).click();
  await rows.last().click();
  await page.getByRole('button', { name: 'Restore app', exact: true }).click();
  await expect(dialog).toContainText('safety copy');
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  expect(requests).toHaveLength(2);
  await page.getByRole('button', { name: 'Restore app', exact: true }).click();
  await dialog.getByRole('button', { name: 'Replace and restore' }).click();
  await expect(dialog).toHaveCount(0);
  expect(requests.at(-1)).toEqual({ url: 'copy-0/restore', method: 'POST', body: { replace: true, confirmed: true } });
  await page.getByRole('button', { name: 'Restore as new app' }).click();
  await dialog.getByRole('button', { name: 'Restore as new app' }).click();
  await expect(dialog).toHaveCount(0);
  expect(requests.at(-1)?.body).toMatchObject({ replace: false });
  await page.getByRole('button', { name: 'Delete backup' }).click();
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  await expect(rows).toHaveCount(32);
  await page.getByRole('button', { name: 'Delete backup' }).click();
  await dialog.getByRole('button', { name: 'Delete backup' }).click();
  await expect(rows).toHaveCount(31);
  expect(requests.at(-1)).toMatchObject({ url: 'copy-0?confirmed=true', method: 'DELETE' });
});

test('My Apps and the explorer use the same local backups', async ({ page }) => {
  const requests = await setup(page);
  await page.goto('/apps?focus=managed:project-2');
  const dialog = page.getByRole('dialog');
  await dialog.getByText('Backups', { exact: true }).click();
  await expect(dialog).toContainText('stay stopped');
  await dialog.getByRole('button', { name: 'Back up now' }).click();
  await dialog.getByRole('link', { name: 'View backups (1)' }).click();
  await expect(page).toHaveURL(/backups\?app=project-2/);
  await expect(page.locator('.backup-item')).toHaveCount(1);
  expect(requests[0]).toEqual({ url: 'projects/project-2', method: 'POST', body: {} });
});

for (const width of [320, 390, 1024, 1366]) {
  test('recover a removed app and navigate backup folders at ' + width, async ({ page }) => {
    await setup(page);
    await page.setViewportSize({ width, height: 830 });
    await page.goto('/backups');
    await expect(page.locator('.backup-item')).toHaveCount(34);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    if (width < 768) await page.getByRole('button', { name: 'Browse folders' }).click();
    await page.getByRole('navigation', { name: 'Backup folders' }).getByRole('button', { name: /Removed/ }).click();
    await page.locator('.backup-item').click();
    await expect(page.getByRole('button', { name: 'Restore app', exact: true })).toHaveCount(0);
    await page.getByRole('button', { name: 'Restore as new app' }).click();
    await expect(page.getByRole('dialog')).toContainText('Existing apps stay untouched');
    await expect(page.getByRole('dialog').locator('input')).toHaveCount(0);
  });
}

test('a queued backup appears on completion without a reload', async ({ page }) => {
  await setup(page);
  let job: { status: string; type: string; subjectId: string; jobId: string; steps: unknown[] } | undefined;
  await page.route('**/api/jobs', route => route.fulfill({ json: job ? [job] : [] }));
  await page.route('**/api/backups', route => route.fulfill({ json: job?.status === 'succeeded' ? [
    { id: 'copy-latest', projectId: job.subjectId, name: 'Jellyfin', created: new Date().toISOString(), bytes: 100 },
  ] : [] }));
  await page.route('**/api/backups/projects/project-3', route => {
    job = { status: 'queued', jobId: 'backup-example', type: 'backup', subjectId: 'project-3',
      steps: [{ id: 'backup', label: 'Back up Jellyfin', status: 'pending' }] };
    return route.fulfill({ json: job });
  });
  await page.goto('/backups?app=project-3');
  await page.getByRole('button', { name: 'Back up Jellyfin' }).click();
  await expect(page.getByRole('button', { name: 'Back up now' })).toBeDisabled();
  job!.status = 'succeeded';
  await expect(page.locator('.backup-item')).toContainText('Latest', { timeout: 6000 });
  await expect(page.getByRole('button', { name: 'Back up now' })).toBeEnabled();
});

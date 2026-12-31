import { expect, test } from 'playwright/test';
import { applicationForProject, installMockApi } from './support/mockApi';

for (const type of ['backup_restore', 'uninstall_app']) {
  test(type + ' failure stays in Activity and releases the app controls', async ({ page }) => {
    await installMockApi(page, 'idle');
    const app = applicationForProject({ id: 'project-one', name: 'Photos', status: 'Running', port: 0, services: ['photos'] });
    const now = new Date().toISOString();
    const message = 'The backup destination is unavailable.';
    let status = 'running';
    await page.route('**/api/jobs', route => route.fulfill({ json: [{
      jobId: 'task', type, subjectId: app.id, status, createdAt: now, updatedAt: now,
      steps: [{ id: 'compose', label: 'Review Photos', status, message: status === 'failed' ? message : 'Working' }],
      error: status === 'failed' ? { code: 'job_failed', message, advancedDetails: {} } : null,
    }] }));
    await page.route('**/api/application-state*', route => route.fulfill({ json: { applications: [app], updatedAt: new Date().toISOString() } }));
    await page.goto('/apps');
    const card = page.getByRole('article');
    await expect(card.getByRole('status')).toBeVisible();
    await expect(card.getByRole('status')).not.toContainText('Running');
    status = 'failed';
    await expect(card.getByRole('status')).toContainText('Running');
    await page.getByRole('button', { name: /Open activity/ }).first().click();
    await page.getByRole('tab', { name: 'History', exact: true }).click();
    const result = page.locator('summary').filter({ has: page.getByRole('img', { name: 'error' }) }).first();
    await result.click();
    await expect(page.getByText(message, { exact: true }).first()).toBeVisible();
    await page.keyboard.press('Escape');
    await page.getByRole('link', { name: 'Manage Photos' }).click();
    await expect(page.getByRole('button', { name: 'Restart', exact: true })).toBeEnabled();
  });
}

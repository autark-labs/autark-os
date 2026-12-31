import { expect, test } from 'playwright/test';
import { applicationForProject, installMockApi } from './support/mockApi';

test('only the matching project ID can open management, including when names match', async ({ page }) => {
  await installMockApi(page, 'idle');
  const apps = ['project-first', 'project-second'].map((id, index) => applicationForProject({
    id, name: 'Photos', status: index ? 'Stopped' : 'Running', port: 0, services: ['photos'], template: 'photos',
  }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    applications: apps, updatedAt: new Date().toISOString(),
  } }));
  await page.goto('/apps?focus=managed:photos');
  await expect(page.getByRole('article')).toHaveCount(2);
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.locator('a[href*="project-second"]').first().click();
  await expect(page.getByRole('dialog', { name: 'Photos' })).toContainText('Stopped');
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await page.getByRole('link', { name: 'Manage Photos' }).first().click();
  await expect(page.getByRole('dialog', { name: 'Photos' })).toContainText('Running');
});

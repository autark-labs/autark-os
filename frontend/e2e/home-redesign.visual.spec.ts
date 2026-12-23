import { expect, test } from 'playwright/test';
import { expectNoHorizontalOverflow, installMockApi, stabilizePage } from './support/mockApi';

test('homepage redesign fits the target desktop viewport', async ({ page }) => {
  await installMockApi(page, 'ready');
  await page.setViewportSize({ width: 1728, height: 960 });
  await page.goto('/home', { waitUntil: 'domcontentloaded' });
  await stabilizePage(page);

  await expect(page.getByRole('heading', { name: /Good (morning|afternoon|evening), Fixture/i })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Your Apps' })).toBeVisible();
  const status = page.getByRole('region', { name: 'System Status' });
  await expect(status).toBeHidden();
  await page.getByRole('button', { name: 'Advanced', exact: true }).press('Enter');
  await expect(status).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Quick Links' })).toBeHidden();
  await expectNoHorizontalOverflow(page);
  await page.screenshot({ path: 'test-results/home-redesign-final.png', fullPage: false });
});

test('homepage redesign remains usable at a compact desktop width', async ({ page }) => {
  await installMockApi(page, 'ready');
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.goto('/home', { waitUntil: 'domcontentloaded' });
  await stabilizePage(page);

  await expect(page.getByRole('heading', { name: /Good (morning|afternoon|evening), Fixture/i })).toBeVisible();
  const status = page.getByRole('region', { name: 'System Status' });
  await expect(status).toBeHidden();
  await page.getByRole('button', { name: 'Advanced', exact: true }).press('Enter');
  await expect(status).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Quick Links' })).toBeHidden();
  await expectNoHorizontalOverflow(page);
});

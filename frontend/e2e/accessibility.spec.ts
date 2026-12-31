import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from 'playwright/test';
import { installMockApi, stabilizePage, type FixtureScenario } from './support/mockApi';

async function openRoute(page: Page, path: string, scenario: FixtureScenario = 'ready') {
  await installMockApi(page, scenario);
  await page.setViewportSize({ width: 1440, height: 1000 });
  await page.goto(path, { waitUntil: 'domcontentloaded' });
  await stabilizePage(page);
}

async function expectNoSeriousAccessibilityViolations(page: Page, include?: string) {
  const builder = new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa']);
  if (include) {
    builder.include(include);
  }
  const results = await builder.analyze();
  const seriousViolations = results.violations.filter((violation) => (
    violation.impact === 'critical' || violation.impact === 'serious'
  ));

  expect(
    seriousViolations,
    seriousViolations.map((violation) => `${violation.id}: ${violation.help}\n${violation.nodes.map((node) => node.html).join('\n')}`).join('\n\n'),
  ).toEqual([]);
}

test('setup flow has no serious or critical axe violations', async ({ page }) => {
  await openRoute(page, '/setup', 'onboarding');
  await expect(page.getByRole('heading', { name: /Name your server/i })).toBeVisible();
  await expectNoSeriousAccessibilityViolations(page);
});

test('home and active job announcement have no serious or critical axe violations', async ({ page }) => {
  await openRoute(page, '/home');
  await expect(page.getByText(/Your Apps/i).first()).toBeVisible();
  await page.getByRole('button', { name: /^Open activity:/i }).click();
  await expect(page.getByRole('tabpanel', { name: /^Now/i })).toContainText(/Backup/i);
  await expectNoSeriousAccessibilityViolations(page);
});

test('app management keeps its background inert without serious or critical axe violations', async ({ page }) => {
  await openRoute(page, '/apps');
  const manageApp = page.getByRole('button', { name: /Manage Vaultwarden with a deliberately long/i });
  await expect(manageApp).toBeVisible();
  await manageApp.click();
  await expect(page.getByRole('dialog', { name: /Vaultwarden/ })).toBeVisible();
  await expect(page.getByRole('link', { name: 'My Apps', exact: true })).toHaveCount(0);
  await expectNoSeriousAccessibilityViolations(page);
});

test('Discover, Access, and Settings have no serious or critical axe violations', async ({ page }) => {
  await openRoute(page, '/discover');
  await expect(page.getByRole('heading', { name: /^Discover$/i })).toBeVisible();
  await expectNoSeriousAccessibilityViolations(page);

  await page.goto('/access', { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: 'Access', exact: true })).toBeVisible();
  await expectNoSeriousAccessibilityViolations(page);

  await page.goto('/settings', { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('textbox', { name: /^Device name/ })).toBeVisible();
  await expectNoSeriousAccessibilityViolations(page, '[role="dialog"]');
});

test('backup restore dialog has no serious or critical axe violations', async ({ page }) => {
  await openRoute(page, '/backups', 'idle');
  await page.getByRole('button', { name: 'Restore app', exact: true }).click();
  await expect(page.getByRole('dialog')).toContainText(/Replace the current settings/i);
  await expectNoSeriousAccessibilityViolations(page);
});

test('canonical app-state failure notices have no serious or critical axe violations', async ({ page }) => {
  await openRoute(page, '/apps', 'app-state-stale');
  await page.getByRole('button', { name: 'App refresh paused', exact: true }).click();
  await expect(page.getByText(/App information may be out of date/)).toBeVisible();
  await expectNoSeriousAccessibilityViolations(page);

  await page.goto('/settings', { waitUntil: 'domcontentloaded' });
  const settingsDialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await settingsDialog.getByRole('button', { name: 'App refresh paused', exact: true }).click();
  await expect(page.getByText(/App information may be out of date/)).toBeVisible();
  await expectNoSeriousAccessibilityViolations(page, '[role="dialog"]');
});

for (const [scenario, path, title] of [
  ['auth-unclaimed', '/home', 'Protect your server'],
  ['auth-claimed', '/home', 'Welcome back'],
  ['idle', '/pro', 'Autark Pro is paused'],
  ['idle', '/missing-page', 'Page not found'],
] as const) {
  test(`${title} has no serious or critical axe violations`, async ({ page }) => {
    await openRoute(page, path, scenario);
    await expect(page.getByRole('heading', { name: title })).toBeVisible();
    await expectNoSeriousAccessibilityViolations(page);
  });
}

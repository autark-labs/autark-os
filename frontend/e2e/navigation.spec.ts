import { expect, test } from 'playwright/test';
import { expectNoHorizontalOverflow, installMockApi } from './support/mockApi';

test('collapsed navigation retains advanced routes, service details, theme and settings', async ({ page }) => {
  await page.setViewportSize({ width: 1024, height: 660 });
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const nav = page.getByRole('navigation', { name: 'Primary navigation' });
  await nav.getByRole('button', { name: 'Advanced' }).click();
  await page.getByRole('button', { name: 'Collapse sidebar' }).press('Enter');
  await nav.getByRole('link', { name: 'Activity Log' }).click();
  await expect(page).toHaveURL(/\/activity$/);
  await page.reload();
  await expect(nav.getByRole('link', { name: 'Activity Log' })).toHaveAttribute('aria-current', 'page');
  await expect(page.getByRole('button', { name: 'Expand sidebar' })).toBeVisible();
  await page.getByRole('button', { name: 'Docker: Ready' }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('Container runtime is available.');
  await expect(dialog.getByRole('link', { name: 'Docker docs' })).toHaveAttribute('href', 'https://docs.docker.com/engine/');
  await dialog.getByRole('button', { name: 'Settings' }).click();
  await expect(page.getByRole('dialog', { name: 'Autark-OS settings' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: 'Docker: Ready' })).toBeFocused();
  await page.getByRole('button', { name: /^Theme:/ }).click();
  await page.getByRole('button', { name: 'Forest' }).click();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: 'Theme: Forest' })).toBeVisible();
  await page.getByRole('button', { name: 'Open settings' }).press('Enter');
  await expect(page.getByRole('dialog', { name: 'Autark-OS settings' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('button', { name: 'Open settings' })).toBeFocused();
  await page.getByRole('button', { name: 'Expand sidebar' }).click();
  await expectNoHorizontalOverflow(page);
});

test('mobile drawer returns focus, closes on navigation and retains access to Settings', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const menu = page.getByRole('button', { name: 'Open navigation' });
  await menu.press('Enter');
  const drawer = page.getByRole('dialog', { name: 'Navigation' });
  await drawer.getByRole('button', { name: 'Advanced' }).click();
  await expect(drawer.getByRole('navigation', { name: 'Primary navigation' }).getByRole('link')).toHaveCount(8);
  await expect(drawer.getByRole('navigation', { name: 'Project links' }).getByRole('link')).toHaveCount(2);
  await drawer.getByRole('button', { name: 'Open settings' }).click();
  await expect(page.getByRole('dialog', { name: 'Autark-OS settings' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(drawer.getByRole('button', { name: 'Open settings' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(menu).toBeFocused();
  await menu.click();
  await drawer.getByRole('link', { name: 'Diagnostics' }).press('Enter');
  await expect(drawer).toBeHidden();
  await expect(page).toHaveURL(/\/diagnostics$/);
  await expectNoHorizontalOverflow(page);
});

test('mobile status retains Tailscale tools, full checks and the diagnostics link', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 660 });
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const trigger = page.getByRole('button', { name: 'Open system status' });
  await trigger.click();
  const status = page.getByRole('dialog', { name: 'System status' });
  await expect(status).toContainText('v0.9.0-fixture');
  await expect(status).toContainText('Runtime storage is writable.');
  await status.getByRole('button', { name: 'Tailscale: Signed in' }).click();
  await expect(page.getByText(/Private links:/i)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Check again' })).toBeInViewport();
  await page.keyboard.press('Escape');
  await expect(status).toBeVisible();
  await status.getByRole('button', { name: 'Settings', exact: true }).click();
  await expect(page.getByRole('dialog', { name: 'Autark-OS settings' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
  await trigger.click();
  await status.getByRole('link', { name: 'Diagnostics' }).click();
  await expect(page).toHaveURL(/\/diagnostics$/);
  await expect(status).toBeHidden();
});

test('Docker setup commands remain accessible and a failed health refresh marks cached results', async ({ page }) => {
  await installMockApi(page, 'idle');
  let failing = false;
  await page.route('**/api/system/doctor', route => failing
    ? route.fulfill({ status: 503, json: { message: 'Check failed' } })
    : route.fulfill({ json: { status: 'needs_attention', checkedAt: '2025-01-15T12:00:00Z',
      checks: [{ id: 'docker', label: 'Docker', status: 'warning', message: 'Runtime unreachable.', detail: 'Check service state.', actionCommand: 'systemctl status docker' }] } }));
  await page.goto('/home');
  const server = page.getByRole('button', { name: 'Open system status' });
  await expect(server).toHaveAccessibleDescription(/Online · 1 check to review/);
  await page.getByRole('button', { name: 'Docker: Needs setup' }).click();
  await expect(page.getByRole('dialog')).toContainText('systemctl status docker');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'Open system status' }).click();
  failing = true;
  await page.getByRole('button', { name: 'Refresh status' }).click();
  await expect(page.getByRole('dialog')).toContainText('Showing the last confirmed checks.');
  await expect(server).toHaveAccessibleDescription(/Checks unavailable/);
  await expect(page.getByRole('button', { name: 'Docker: Unavailable' })).toBeVisible();
  await expect(page.getByRole('dialog')).toContainText('Runtime unreachable.');
});

test('header fits every layout with a long device name and one Activity control', async ({ page }) => {
  await installMockApi(page, 'ready');
  await page.route('**/api/system/settings', route => route.fulfill({ json: { deviceName: 'Server'.repeat(40) } }));
  await page.goto('/home');
  const header = page.getByRole('banner', { name: 'System status' });
  await expect(header.getByRole('button', { name: 'Open system status' })).toContainText('ServerServer');
  for (const width of [320, 390, 768, 1024, 1280, 1440]) {
    await page.setViewportSize({ width, height: 720 });
    await expect(page.getByRole('button', { name: width >= 1024 ? 'Collapse sidebar' : 'Open navigation' })).toBeVisible();
    await expect(page.getByRole('button', { name: /^Open activity:/ })).toHaveCount(1);
    expect(await header.evaluate(element => element.scrollWidth <= element.clientWidth)).toBe(true);
    await expectNoHorizontalOverflow(page);
  }
});

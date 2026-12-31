import { expect, test, type Page } from 'playwright/test';
import { installMockApi } from './support/mockApi';

test.use({ storageState: { cookies: [], origins: [] } });

const intro = (page: Page) => page.getByRole('dialog', { name: 'Welcome to Autark-OS' });
const replay = (page: Page) => page.getByRole('button', { name: 'Replay Autark-OS intro' });

async function expectProjectLinks(page: Page) {
  const links = page.getByRole('navigation', { name: 'Project links' });
  for (const [name, href] of [
    ['Autark-OS on GitHub', 'https://github.com/autark-labs/autark-os'],
    ['Autark-OS website', 'https://www.autarklabs.com/projects/autark-os'],
  ]) {
    const link = links.getByRole('link', { name });
    await expect(link).toBeInViewport();
    await expect(link).toHaveAttribute('href', href);
    await expect(link).toHaveAttribute('target', '_blank');
    await expect(link).toHaveAttribute('rel', /noreferrer/);
  }
}

test('first visit plays the transition once while the dashboard loads, then the sidebar can replay it', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/discover');
  await expect(intro(page)).toBeVisible();
  await expect(intro(page).locator('svg[viewBox="0 0 960 540"] path').first()).toBeAttached();
  await expect(page.locator('main h1').first()).toHaveText('Discover');
  await expect(intro(page)).toBeVisible();
  await expect(intro(page)).toHaveCount(0);
  await expectProjectLinks(page);
  await page.reload();
  await expect(replay(page)).toBeVisible();
  await expect(intro(page)).toHaveCount(0);
  await replay(page).click();
  await expect(intro(page)).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(intro(page)).toHaveCount(0);
  await expect(replay(page)).toBeFocused();
  await expect(page).toHaveURL(/\/discover$/);
  await page.getByRole('button', { name: 'Collapse sidebar' }).click();
  await expectProjectLinks(page);
  await replay(page).click();
  await intro(page).getByRole('button', { name: 'Skip intro' }).click();
  await expect(replay(page)).toBeFocused();
  const size = await page.locator('link[rel="icon"]').evaluate(async (link: HTMLLinkElement) => {
    const icon = new Image();
    icon.src = link.href;
    await icon.decode();
    return [icon.naturalWidth, icon.naturalHeight];
  });
  expect(size).toEqual([96, 96]);
});

test('skipping at sign-in persists and replay preserves the current form', async ({ page }) => {
  await installMockApi(page, 'auth-claimed');
  await page.goto('/home');
  await intro(page).getByRole('button', { name: 'Skip intro' }).click();
  const password = page.getByRole('textbox', { name: 'Admin password' });
  await password.fill('in progress');
  await replay(page).click();
  await expect(intro(page)).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(password).toHaveValue('in progress');
  await page.reload();
  await expect(password).toBeVisible();
  await expect(intro(page)).toHaveCount(0);
});

test('mobile drawer supports replay and both links with automatic motion disabled', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 640 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const menu = page.getByRole('button', { name: 'Open navigation' });
  await expect(menu).toBeVisible();
  await expect(intro(page)).toHaveCount(0);
  await menu.click();
  await expectProjectLinks(page);
  await replay(page).click();
  await expect(intro(page)).toBeVisible();
  await intro(page).getByRole('button', { name: 'Skip intro' }).click();
  await expect(replay(page)).toBeFocused();
  await expectProjectLinks(page);
  await replay(page).press('Enter');
  await expect(intro(page)).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(intro(page)).toHaveCount(0);
  await expect(replay(page)).toBeFocused();
  await expectProjectLinks(page);
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await page.reload();
  await expect(menu).toBeVisible();
  await expect(intro(page)).toHaveCount(0);
});

test('a Settings bookmark keeps the intro skippable and opens Settings afterward', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/settings');
  await expect(page).toHaveURL(/\/home\?settings=open$/);
  const settings = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await expect(settings).toHaveCount(0);
  await intro(page).getByRole('button', { name: 'Skip intro' }).click();
  await expect(settings.getByRole('textbox', { name: 'Device name' })).toBeVisible();
});

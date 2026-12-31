import { expect, test, type Page } from 'playwright/test';
import { installMockApi } from './support/mockApi';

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

test('the first visit animates only the logo while navigation stays available', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/discover');
  const logo = replay(page);
  const animation = logo.locator('svg');
  await expect(animation).toBeVisible();
  await expect(animation).toHaveAttribute('viewBox', '0 0 509 96');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  const bounds = await logo.boundingBox();
  await page.getByRole('link', { name: 'Home', exact: true }).click();
  await expect(page).toHaveURL(/\/home$/);
  await expect(animation).toBeVisible();
  await expect(logo.locator('img')).toBeVisible();
  expect(await logo.boundingBox()).toEqual(bounds);
  await expectProjectLinks(page);
  await page.reload();
  await expect(logo.locator('img')).toBeVisible();
  await expect(animation).toHaveCount(0);
  await logo.click();
  await expect(animation).toBeVisible();
  await page.getByRole('button', { name: 'Collapse sidebar' }).click();
  await expect(animation).toHaveAttribute('viewBox', '0 0 96 96');
  await expectProjectLinks(page);
  await logo.press('Enter');
  await expect(animation).toBeVisible();
  await expect(page).toHaveURL(/\/home$/);
});

test('sign-in accepts typing during the animation and keeps edits on replay', async ({ page }) => {
  await installMockApi(page, 'auth-claimed');
  await page.setViewportSize({ width: 390, height: 690 });
  await page.goto('/home');
  const logo = replay(page);
  const password = page.getByRole('textbox', { name: 'Admin password' });
  await expect(logo.locator('svg')).toBeVisible();
  expect((await logo.boundingBox())!.x).toBeLessThan(32);
  expect((await logo.boundingBox())!.y).toBeLessThan(32);
  await password.fill('in progress');
  await expect(logo.locator('svg')).toBeVisible();
  await expect(password).toBeFocused();
  await logo.click();
  await expect(password).toHaveValue('in progress');
  await page.reload();
  await expect(logo.locator('img')).toBeVisible();
  await expect(logo.locator('svg')).toHaveCount(0);
});

test('mobile reduced motion skips autoplay and the logo in either location can replay', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 640 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const headerLogo = page.getByRole('banner').getByRole('button', { name: 'Replay Autark-OS intro' });
  await expect(headerLogo.locator('img')).toBeVisible();
  await headerLogo.click();
  await expect(headerLogo.locator('svg')).toHaveAttribute('viewBox', '0 0 96 96');
  await page.getByRole('button', { name: 'Open navigation' }).click();
  const drawer = page.getByRole('dialog', { name: 'Navigation' });
  const logo = drawer.getByRole('button', { name: 'Replay Autark-OS intro' });
  await logo.press('Enter');
  await expect(logo.locator('svg')).toHaveAttribute('viewBox', '0 0 509 96');
  await expectProjectLinks(page);
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await page.emulateMedia({ reducedMotion: 'no-preference' });
  await page.reload();
  await expect(headerLogo.locator('img')).toBeVisible();
});

test('a Settings bookmark opens immediately while the sidebar animation plays', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/settings');
  const settings = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await expect(settings.getByRole('textbox', { name: 'Device name' })).toBeVisible();
  await expect(page.locator('aside button[aria-label="Replay Autark-OS intro"] svg')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(settings).toHaveCount(0);
});

test('favicon has a solid black background, rounded transparent corners and cyan bays', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const pixels = await page.locator('link[rel="icon"]').evaluate(async (link: HTMLLinkElement) => {
    const icon = new Image();
    icon.src = link.href;
    await icon.decode();
    const ctx = document.createElement('canvas').getContext('2d')!;
    ctx.drawImage(icon, 0, 0, 96, 96);
    const sample = (x: number, y: number) => Array.from(ctx.getImageData(x, y, 1, 1).data);
    return { corner: sample(0, 0), background: sample(48, 48), bays: sample(48, 28) };
  });
  expect(pixels.corner[3]).toBe(0);
  expect(pixels.background).toEqual([0, 0, 0, 255]);
  expect(pixels.bays).toEqual([85, 216, 238, 255]);
});

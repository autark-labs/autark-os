import { expect, test } from 'playwright/test';
import { expectNoHorizontalOverflow, installMockApi } from './support/mockApi';

const setupCode = 'TEST-LOCAL-CODE';
const password = 'correct horse battery';

test('a rejected logout keeps the session visible and offers an honest retry', async ({ page }) => {
  await installMockApi(page, 'auth-claimed');
  await page.goto('/home');
  await page.getByRole('textbox', { name: 'Admin password', exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Log out of Autark-OS' }).first()).toBeVisible();
  await page.route('**/api/admin/security/logout', (route) => route.fulfill({ status: 503, json: { message: 'Unavailable' } }));
  await page.getByRole('button', { name: 'Log out of Autark-OS' }).first().click();
  await expect(page.getByText('Log out was not confirmed', { exact: true })).toBeVisible();
  await expect(page.getByText('Browser session ended', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Welcome back' })).toHaveCount(0);
  await page.unroute('**/api/admin/security/logout');
  await page.getByRole('button', { name: 'Log out of Autark-OS' }).first().click();
  await expect(page.getByText('You are logged out. Log in again when you are ready.')).toBeVisible();
});

test('a lost successful logout response is reconciled with the server', async ({ page }) => {
  const auth = await installMockApi(page, 'auth-claimed');
  await page.goto('/home');
  await page.getByRole('textbox', { name: 'Admin password', exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Log out of Autark-OS' }).first()).toBeVisible();
  let checkedAfterLogout = false;
  await page.route('**/api/admin/security/logout', async (route) => {
    auth.expireAdminSession();
    await route.abort('connectionreset');
  });
  page.on('request', (request) => { if (request.url().endsWith('/api/admin/security/session') && request.method() === 'GET') checkedAfterLogout = true; });
  await page.getByRole('button', { name: 'Log out of Autark-OS' }).first().click();
  await expect(page.getByText('You are logged out. Log in again when you are ready.')).toBeVisible();
  expect(checkedAfterLogout).toBe(true);
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
});

test('unreachable logout and session checks never claim success', async ({ page }) => {
  await installMockApi(page, 'auth-claimed');
  await page.goto('/home');
  await page.getByRole('textbox', { name: 'Admin password', exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Log out of Autark-OS' }).first()).toBeVisible();
  await page.route('**/api/admin/security/logout', (route) => route.abort());
  await page.route('**/api/admin/security/session', (route) => route.abort());
  await page.getByRole('button', { name: 'Log out of Autark-OS' }).first().click();
  await expect(page.getByText('Log out was not confirmed', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Welcome back' })).toHaveCount(0);
});

test('only trusted interaction renews the session and logout clears cached data', async ({ page }) => {
  await installMockApi(page, 'auth-claimed');
  let storageReads = 0;
  page.on('request', (request) => { if (new URL(request.url()).pathname === '/api/system/storage') storageReads++; });
  await page.goto('/storage');
  await page.getByRole('textbox', { name: 'Admin password', exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Storage', exact: true, level: 1 })).toBeVisible();
  let renewals = 0;
  page.on('request', (request) => { if (request.url().endsWith('/api/admin/security/session') && request.method() === 'POST') renewals++; });
  await page.evaluate(() => window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Shift' })));
  await page.waitForTimeout(500);
  expect(renewals).toBe(0);
  await page.keyboard.press('Shift');
  await expect.poll(() => renewals).toBe(1);
  await page.keyboard.press('Shift');
  expect(renewals).toBe(1);
  // Read the real query cache only after the page has populated it.
  expect(await page.evaluate(async () => (await import('/src/repositories/queryClient.ts')).queryClient.getQueryCache().getAll().length)).toBeGreaterThan(0);
  const readsBeforeLogout = storageReads;
  await page.getByRole('button', { name: 'Log out of Autark-OS' }).first().focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
  expect(await page.evaluate(async () => (await import('/src/repositories/queryClient.ts')).queryClient.getQueryCache().getAll().length)).toBe(0);
  await page.getByRole('textbox', { name: 'Admin password', exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Storage', exact: true, level: 1 })).toBeVisible();
  await expect.poll(() => storageReads).toBeGreaterThan(readsBeforeLogout);
});

test('claims an unclaimed appliance without disclosing the local setup proof', async ({ page }) => {
  await installMockApi(page, 'auth-unclaimed');
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/storage');

  await expect(page.getByRole('heading', { name: 'Protect your server' })).toBeVisible();
  await expect(page.getByRole('list', { name: 'Setup progress' }).getByText('Owner')).toHaveAttribute('aria-current', 'step');
  await expect(page.getByText('sudo autark-os admin setup-code')).toBeHidden();
  await page.getByText('Can’t find the code?').click();
  await expect(page.getByText('sudo autark-os admin setup-code')).toBeVisible();
  await expect(page.getByText(setupCode)).toHaveCount(0);
  await expectNoHorizontalOverflow(page);
  await page.getByLabel('Confirm setup code').fill(setupCode);
  await page.getByRole('textbox', { name: 'Admin password', exact: true }).fill(password);
  await page.getByRole('button', { name: 'Claim and continue' }).click();

  await expect(page).toHaveURL(/\/storage$/);
  await expect(page.getByRole('heading', { name: 'Storage', exact: true, level: 1 })).toBeVisible();
  await page.getByRole('button', { name: 'Open system status' }).click();
  await page.locator('button[aria-label="Log out of Autark-OS"]:visible').click();
  await expect(page.getByText('You are logged out. Log in again when you are ready.')).toBeVisible();
});

test('logs in, logs out, and shows the local root recovery handoff', async ({ page }) => {
  await installMockApi(page, 'auth-claimed');
  await page.goto('/home');

  await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
  await expect(page.getByText('sudo autark-os admin reset-password')).toBeHidden();
  await page.getByText('Forgot your password?').click();
  await expect(page.getByText('sudo autark-os admin reset-password')).toBeVisible();
  await page.getByRole('textbox', { name: 'Admin password', exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).toHaveURL(/\/home$/);

  await page.getByRole('button', { name: 'Log out of Autark-OS' }).first().click();
  await expect(page.getByText('You are logged out. Log in again when you are ready.')).toBeVisible();
});

test('an expired cookie session returns an unauthorized deep link to one login flow', async ({ page }) => {
  const auth = await installMockApi(page, 'auth-claimed');
  await page.goto('/backups');
  await page.getByRole('textbox', { name: 'Admin password', exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Backups' })).toBeVisible();

  auth.expireAdminSession();
  await page.reload();

  await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
  await expect(page).toHaveURL(/\/backups$/);
  await expect(page.getByRole('alert')).toHaveCount(0);
});

for (const width of [390, 1280]) {
  test(`owner can end other sessions from Security at ${width}px without signing out here`, async ({ page }) => {
    await page.setViewportSize({ width, height: 844 });
    await installMockApi(page, 'auth-claimed');
    let attempts = 0;
    await page.route('**/api/admin/security/logout-others', route => {
      expect(route.request().method()).toBe('POST');
      return route.fulfill({ status: ++attempts === 1 ? 503 : 204 });
    });
    await page.goto('/settings');
    await page.getByRole('textbox', { name: 'Admin password' }).fill(password);
    await page.getByRole('button', { name: 'Sign in', exact: true }).click();
    const settings = page.getByRole('dialog', { name: 'Autark-OS settings' });
    await settings.getByRole('button', { name: /^Network/ }).click();
    const trigger = settings.getByRole('button', { name: 'Sign out other sessions' });
    const confirm = page.getByRole('alertdialog');
    await trigger.click();
    await expect(confirm).toContainText('Separate app logins');
    await page.keyboard.press('Escape');
    await expect(trigger).toBeFocused();
    expect(attempts).toBe(0);
    for (const result of ['Could not confirm sign-out', 'Other dashboard sessions ended']) {
      await trigger.click();
      await confirm.getByRole('button', { name: 'Sign out other sessions' }).click();
      await expect(page.getByText(result, { exact: true }).first()).toBeVisible();
      await expect(trigger).toBeEnabled();
    }
    await expectNoHorizontalOverflow(page);
    expect(attempts).toBe(2);
  });
}

test('another tab ending access clears pending work and cached recommendations', async ({ page, context }) => {
  await installMockApi(page, 'auth-claimed');
  await page.goto('/storage');
  await page.getByRole('textbox', { name: 'Admin password' }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Storage', level: 1 })).toBeVisible();
  await page.evaluate(() => localStorage.setItem('autark-os:dismissed-recommendations', '{"one":"owner-only"}'));
  const sibling = await context.newPage();
  await sibling.goto('/favicon.ico');
  await sibling.evaluate(() => new BroadcastChannel('autark-os-admin-session').postMessage('logout'));
  await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
  expect(await page.evaluate(() => localStorage.getItem('autark-os:dismissed-recommendations'))).toBeNull();
  expect(await page.evaluate(async () => (await import('/src/repositories/queryClient.ts')).queryClient.getQueryCache().getAll().length)).toBe(0);
});

test('a denied extension request ends the owner view', async ({ page }) => {
  await installMockApi(page, 'auth-claimed');
  await page.goto('/home');
  await page.getByRole('textbox', { name: 'Admin password' }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Log out of Autark-OS' }).first()).toBeVisible();
  await page.route('**/api/v1/extensions/*/ui-manifest', route => route.fulfill({ status: 401 }));
  await page.getByRole('link', { name: 'Discover', exact: true }).first().click();
  await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
});

test('a revoked owner cannot use the sign-out control to claim a successful change', async ({ page }) => {
  await installMockApi(page, 'auth-claimed');
  await page.goto('/settings');
  await page.getByRole('textbox', { name: 'Admin password' }).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  const settings = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await settings.getByRole('button', { name: /^Network/ }).click();
  await settings.getByRole('button', { name: 'Sign out other sessions' }).click();
  await page.route('**/api/admin/security/logout-others', route => route.fulfill({ status: 401 }));
  await page.getByRole('alertdialog').getByRole('button', { name: 'Sign out other sessions' }).click();
  await expect(page.getByRole('heading', { name: 'Welcome back' })).toBeVisible();
  await expect(page.getByText('Other dashboard sessions ended')).toHaveCount(0);
  await expect(settings).toHaveCount(0);
});

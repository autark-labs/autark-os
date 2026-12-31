import { expect, test, type Page } from 'playwright/test';
import { installMockApi } from './support/mockApi';

async function setupState(page: Page, step = 3) {
  await installMockApi(page, 'onboarding');
  await page.goto('/setup');
  const state = await page.evaluate(async () => (await fetch('/api/system/onboarding')).json());
  Object.assign(state, { currentStep: step, backupPosture: 'routine', recommendedApps: [], privateAccessChoice: 'local-only' });
  state.doctor.readiness.canCompleteOnboarding = true;
  state.doctor.readiness.finishAnywayRequiresAdvanced = false;
  const writes: Record<string, unknown>[] = [];
  await page.route('**/api/system/onboarding', async route => {
    if (route.request().method() === 'PUT') {
      const update = route.request().postDataJSON(); writes.push(update); Object.assign(state, update);
    }
    return route.fulfill({ json: state });
  });
  await page.route('**/api/setup/progress', route => route.fulfill({ json: { setupComplete: state.status === 'complete', completedSteps: [], skippedSteps: [] } }));
  await page.reload();
  return { state, writes };
}

test('new server setup explains Docker and manual backups without offering drive or schedule controls', async ({ page }) => {
  const { state, writes } = await setupState(page, 0);
  await expect(page.getByText(/Docker stores saved folders/)).toBeVisible();
  await expect(page.getByText(/Run routine backups|External backup location|Choose another drive/)).toHaveCount(0);
  await page.getByLabel('Device name').fill('Lake House');
  await page.getByRole('button', { name: 'Review setup', exact: true }).click();
  await expect(page.getByText('Manual on this server')).toBeVisible();
  await expect(page.getByText(/Open Backups/)).toBeVisible();
  await page.getByRole('button', { name: 'Back', exact: true }).click();
  await page.reload();
  await expect(page.getByLabel('Device name')).toHaveValue('Lake House');
  await page.getByRole('button', { name: 'Review setup', exact: true }).click();
  await page.route('**/api/system/onboarding/complete', route => { state.status = 'complete'; return route.fulfill({ json: state }); });
  await page.getByRole('button', { name: 'Finish setup', exact: true }).click();
  await expect(page).toHaveURL(/\/home$/);
  expect(writes.every(update => !('automaticBackupsEnabled' in update))).toBe(true);
  expect(state.backupPosture).toBe('later');
  expect(state.recommendedApps).toEqual([]);
  expect(writes.some(write => 'backupDestination' in write || 'backupDriveIdentity' in write)).toBe(false);
});

test('pending save freezes choices and failed save retains edits for retry', async ({ page }) => {
  await setupState(page);
  const name = page.getByLabel('Device name');
  await name.fill('Lake House');
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  await page.route('**/api/system/onboarding', async route => {
    if (route.request().method() !== 'PUT') return route.fallback();
    await pending;
    return route.fulfill({ status: 409, json: { message: 'Unable to save setup.' } });
  });
  await page.getByRole('button', { name: 'Review setup', exact: true }).click();
  await expect(name).toBeDisabled();
  release();
  await expect(page.getByRole('alert')).toContainText('Unable to save setup');
  await expect(name).toBeEnabled();
  await expect(name).toHaveValue('Lake House');
  await expect(page.getByRole('button', { name: 'Review setup', exact: true })).toBeEnabled();
});

for (const committed of [true, false]) {
  test(`lost finish response ${committed ? 'reconciles committed completion' : 'keeps uncommitted setup retryable'}`, async ({ page }) => {
    const { state } = await setupState(page, 5);
    await page.route('**/api/system/onboarding/complete', route => {
      if (committed) state.status = 'complete';
      return route.fulfill({ status: 503, json: { message: 'Response lost; try again.' } });
    });
    await page.getByRole('button', { name: 'Finish setup', exact: true }).click();
    if (committed) await expect(page).toHaveURL(/\/home$/);
    else {
      await expect(page.getByRole('alert')).toContainText('Response lost');
      await expect(page.getByRole('button', { name: 'Finish setup', exact: true })).toBeEnabled();
      await page.route('**/api/system/onboarding/complete', route => { state.status = 'complete'; return route.fulfill({ json: state }); });
      await page.getByRole('button', { name: 'Finish setup', exact: true }).click();
      await expect(page).toHaveURL(/\/home$/);
    }
  });
}

test('fresh server blocker replaces stale ready state after Finish', async ({ page }) => {
  const { state } = await setupState(page, 5);
  await page.route('**/api/system/onboarding/complete', route => {
    state.doctor.readiness.canCompleteOnboarding = false;
    state.doctor.readiness.summary = 'Runtime storage is not writable.';
    return route.fulfill({ status: 409, json: { message: state.doctor.readiness.summary } });
  });
  await page.getByRole('button', { name: 'Finish setup', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('Runtime storage is not writable');
  await expect(page.getByRole('button', { name: 'Finish setup', exact: true })).toBeDisabled();
  await page.getByRole('button', { name: 'Back', exact: true }).click();
  await expect(page.getByLabel('Access after setup')).toHaveValue('local-only');
});

test('mobile keyboard finish acknowledges optional work and opens actual private-access guide', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const { state } = await setupState(page, 5);
  state.privateAccessChoice = 'setup-now';
  state.tailscaleConnected = false;
  state.doctor.readiness.finishAnywayRequiresAdvanced = true;
  const tailscale = await page.evaluate(async () => (await fetch('/api/network/tailscale/status')).json());
  await page.route('**/api/network/tailscale/status', route => route.fulfill({ json: { ...tailscale, connected: false } }));
  await page.route('**/api/network/tailscale/connect-guide', route => route.fulfill({ json: { headline: 'Connect Autark-OS to Tailscale', summary: 'Connect this server.', steps: ['Authenticate this host.'], installUrl: 'https://tailscale.com/download', connectCommand: 'sudo tailscale up' } }));
  await page.reload();
  await expect(page.getByRole('button', { name: 'Finish setup', exact: true })).toBeDisabled();
  const acknowledgement = page.getByRole('checkbox', { name: /Finish with optional work remaining/ });
  await acknowledgement.focus();
  await page.keyboard.press('Space');
  await page.route('**/api/system/onboarding/complete', route => {
    expect(route.request().postDataJSON()).toEqual({ acknowledgeOptionalWork: true });
    state.status = 'complete'; return route.fulfill({ json: state });
  });
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  await page.getByRole('button', { name: 'Finish anyway', exact: true }).click();
  await expect(page).toHaveURL(/\/access\?tab=advanced$/);
  await expect(page.getByText('Connect Autark-OS to Tailscale', { exact: true })).toBeVisible();
});

test('first-load failure is unavailable and retry restores saved choices', async ({ page }) => {
  await setupState(page);
  let unavailable = true;
  await page.route('**/api/system/onboarding', route => unavailable
    ? route.fulfill({ status: 503, json: { message: 'Setup storage is temporarily unavailable.' } })
    : route.fallback());
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Autark-OS is unavailable', exact: true })).toBeVisible();
  await expect(page.getByLabel('Device name')).toHaveCount(0);
  unavailable = false;
  await page.getByRole('button', { name: 'Try again', exact: true }).click();
  await expect(page.getByLabel('Device name')).toBeVisible();
});

test('mobile setup hides legacy destinations and keeps existing apps separate', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  const { state, writes } = await setupState(page, 0);
  state.appDrive = 'Maple SSD · 714 GB free';
  state.backupDrives = [{ label: 'River USB', path: '/mnt/river/autark-os-backups', identity: 'river-id', usableBytes: 10000000000 }];
  const host = await page.evaluate(async () => (await fetch('/api/system/setup-status')).json());
  host.existingInstall.resources = [{ id: 'prior', label: 'Previous library', summary: 'Owned by another installation' }];
  await page.route('**/api/system/setup-status', route => route.fulfill({ json: host }));
  let installs = 0;
  page.on('request', request => { if (request.url().endsWith('/install')) installs++; });
  await page.reload();
  await expect(page.getByRole('list', { name: 'Setup progress' }).getByText('Server')).toHaveAttribute('aria-current', 'step');
  await expect(page.getByText(/Previous library/)).toBeVisible();
  await expect(page.getByText(/Maple SSD|River USB/)).toHaveCount(0);
  await page.getByLabel('Device name').fill('Lake House');
  await page.getByRole('button', { name: 'Review setup' }).click();
  await expect(page.getByText('Docker storage on this server')).toBeVisible();
  await page.reload();
  await expect(page.getByText('Lake House')).toBeVisible();
  await expect(page.getByText(/Previous library/)).toBeVisible();
  expect(writes).toEqual([expect.objectContaining({ currentStep: 5, recommendedApps: [], backupPosture: 'later',
    deviceName: 'Lake House' })]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
  expect(installs).toBe(0);
});

test('private access choice survives setup review and going back', async ({ page }) => {
  const { state, writes } = await setupState(page, 0);
  state.tailscaleConnected = false;
  await page.reload();
  const access = page.getByLabel('Access after setup');
  await access.selectOption('setup-now');
  await expect(page.getByText(/Access will guide you/)).toBeVisible();
  await page.getByRole('button', { name: 'Review setup' }).click();
  await expect(page.getByText('Set up Tailscale next', { exact: true })).toBeVisible();
  expect(writes.at(-1)).toMatchObject({ privateAccessChoice: 'setup-now' });
  await page.getByRole('button', { name: 'Back', exact: true }).click();
  await expect(access).toHaveValue('setup-now');
});

import { expect, test } from 'playwright/test';
import { expectNoHorizontalOverflow, installMockApi } from './support/mockApi';

const target = { id: 'maple', label: 'Maple SSD', free: 20e9, reason: '' };
const status = { current: 'System drive', connected: true, free: 10e9, previous: null,
  choices: [target, { id: 'river', label: 'River', free: 50e9, reason: 'Keep this drive separate for backups.' }],
  backup: 'River' };

test('Storage requires review and shows a stale drive failure without retrying the move', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await installMockApi(page, 'idle');
  await page.goto('/storage');
  const report = await page.evaluate(async () => (await fetch('/api/system/storage')).json());
  Object.assign(report, { appDriveLabel: status.current, appDriveConnected: true, appDriveFree: status.free });
  await page.route('**/api/system/storage', route => route.fulfill({ json: report }));
  await page.route('**/api/system/app-drive', route => route.fulfill({ json: status }));
  await page.route('**/api/system/app-drive/review', route => route.fulfill({ json: {
    ...status, target, token: 'reviewed', apps: [{ name: 'FreshRSS', running: true }, { name: 'Vaultwarden', running: false }], bytes: 10000,
  } }));
  let moves = 0;
  await page.route('**/api/system/app-drive/move', route => {
    expect(route.request().postDataJSON()).toEqual({ token: 'reviewed' });
    moves++;
    return route.fulfill({ status: 400, json: { message: 'The drive changed. Review again.' } });
  });
  await page.reload();
  const trigger = page.getByRole('button', { name: 'Change app drive' });
  await trigger.click();
  const dialog = page.getByRole('dialog');
  await dialog.getByText('Choose another drive').click();
  await expect(dialog.getByRole('radio', { name: /River/ })).toBeDisabled();
  await dialog.getByRole('button', { name: 'Review move' }).click();
  await expect(dialog.getByText(/Vaultwarden · Stays stopped/)).toBeVisible();
  expect(moves).toBe(0);
  await expectNoHorizontalOverflow(page);
  await dialog.getByRole('button', { name: 'Pause and move apps' }).click();
  await expect(dialog.getByRole('alert')).toContainText('drive changed');
  expect(moves).toBe(1);
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
});

test('Setup applies only the chosen eligible drive at review', async ({ page }) => {
  await installMockApi(page, 'onboarding');
  await page.goto('/setup');
  const state = await page.evaluate(async () => (await fetch('/api/system/onboarding')).json());
  state.currentStep = 0;
  state.backupPosture = 'later';
  const inventory = await page.evaluate(async () => (await fetch('/api/application-state')).json());
  await page.route('**/api/application-state**', route => route.fulfill({ json: { ...inventory, applications: [] } }));
  await page.route('**/api/system/onboarding', route => {
    if (route.request().method() === 'PUT') Object.assign(state, route.request().postDataJSON());
    return route.fulfill({ json: state });
  });
  await page.route('**/api/system/app-drive', route => route.fulfill({ json: status }));
  let changes = 0;
  await page.route('**/api/system/app-drive/setup', route => {
    expect(route.request().postDataJSON()).toEqual({ id: 'maple' });
    changes++;
    state.appDrive = target.label;
    return route.fulfill({ json: { ...status, current: target.label } });
  });
  await page.reload();
  await page.getByText('Choose another drive').click();
  await page.getByRole('radio', { name: /Maple SSD/ }).click();
  expect(changes).toBe(0);
  await page.getByRole('button', { name: 'Review setup', exact: true }).click();
  await expect(page.getByText('Maple SSD', { exact: true })).toBeVisible();
  expect(changes).toBe(1);
});

test('a move survives reload and the finished job refreshes the active drive', async ({ page }) => {
  await installMockApi(page, 'idle');
  const job = { jobId: 'drive', type: 'app_drive', subjectId: 'storage', status: 'running', currentStep: 'copy',
    steps: [{ id: 'copy', label: 'Copy app data', status: 'running', message: 'Copying' }],
    createdAt: '2026-12-22T12:00:00Z', updatedAt: '2026-12-22T12:00:00Z' };
  await page.route('**/api/jobs', route => route.fulfill({ json: [job] }));
  await page.route('**/api/system/app-drive', route => route.fulfill({ json: job.status === 'running' ? status : {
    ...status, current: target.label, previous: 'system', choices: [{ ...target, label: 'System drive', id: 'system' }],
  } }));
  await page.goto('/storage');
  await page.getByRole('button', { name: 'View move' }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('Keep both drives connected');
  await page.reload();
  await page.getByRole('button', { name: 'View move' }).click();
  await expect(dialog).toContainText('Keep both drives connected');
  job.status = 'succeeded';
  job.steps[0].status = 'succeeded';
  job.updatedAt = '2026-12-22T12:01:00Z';
  await expect(dialog.getByRole('button', { name: 'Review moving back' })).toBeVisible();
  await expect(dialog).toContainText('Current drive · Maple SSD');
});

test('an owner can reconnect the app drive before finishing setup', async ({ page }) => {
  await installMockApi(page, 'onboarding');
  let connected = false;
  await page.route('**/api/system/app-drive', route => route.fulfill({ json: { ...status, connected } }));
  await page.route('**/api/system/app-drive/reconnect', route => {
    connected = true;
    return route.fulfill({ json: status });
  });
  await page.goto('/setup');
  await page.getByRole('button', { name: 'Check reconnected drive' }).click();
  await expect(page.getByRole('button', { name: 'Review setup', exact: true })).toBeEnabled();
});

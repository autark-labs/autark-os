import { expect, test, type Locator } from 'playwright/test';
import { installMockApi, stabilizePage } from './support/mockApi';

test('Settings does not claim appliance readiness when setup needs attention', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/home');
  const setup = await page.evaluate(async () => (await fetch('/api/system/setup-status')).json());
  await page.route('**/api/system/setup-status', route => route.fulfill({ json: { ...setup, status: 'ready_with_notes', headline: 'Tailscale needs sign-in' } }));
  await page.getByRole('button', { name: 'Open settings' }).click();
  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await expect(dialog.getByRole('textbox', { name: /^Device name/ })).toBeVisible();
  await expect(dialog.getByText('Appliance ready', { exact: true })).toHaveCount(0);
  await expect(dialog.getByText('Core services and private access are healthy.', { exact: true })).toHaveCount(0);
});

async function openSettings(page: Parameters<typeof installMockApi>[0]) {
  await installMockApi(page, 'ready');
  await page.setViewportSize({ width: 1440, height: 1000 });
  await page.goto('/home', { waitUntil: 'domcontentloaded' });
  await stabilizePage(page);
  await page.getByRole('button', { name: 'Open settings' }).click();
}

async function expectActionsWithinDialog(dialog: Locator) {
  const dialogBounds = await dialog.boundingBox();
  expect(dialogBounds, 'confirmation dialog should be rendered').not.toBeNull();

  for (const actionName of ['Keep editing', 'Discard changes', 'Save and close']) {
    const actionBounds = await dialog.getByRole('button', { name: actionName }).boundingBox();
    expect(actionBounds, `${actionName} should be rendered`).not.toBeNull();
    expect(actionBounds!.x).toBeGreaterThanOrEqual(dialogBounds!.x);
    expect(actionBounds!.x + actionBounds!.width).toBeLessThanOrEqual(dialogBounds!.x + dialogBounds!.width);
  }
}

for (const entry of [
  { path: '/settings', section: 'General' },
  { path: '/home?settings=open', section: 'General' },
  { path: '/diagnostics', button: 'Settings Host setup checks and appliance runtime checks.', section: 'Advanced' },
]) {
  test(`Settings opens one workbench at ${entry.section} from ${entry.path}`, async ({ page }) => {
    await installMockApi(page, 'ready');
    await page.goto(entry.path);
    if (entry.path === '/diagnostics') await page.getByRole('button', { name: 'System details', exact: true }).click();
    if (entry.button) await page.getByRole('button', { name: entry.button, exact: true }).click();
    const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
    await expect(dialog).toHaveCount(1);
    await expect(dialog.getByRole('region', { name: 'Settings workspace' })).toHaveCount(1);
    await expect(dialog.getByRole('heading', { name: entry.section, exact: true }).first()).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(dialog).toHaveCount(0);
    if (entry.path === '/settings') {
      await expect(page).toHaveURL(/\/home\?settings=open$/);
      await expect(page.getByRole('heading', { name: 'Your Apps', exact: true })).toBeVisible();
      await expect(dialog).toHaveCount(0);
    }
    if (entry.button) await expect(page.getByRole('button', { name: entry.button, exact: true })).toBeFocused();
  });
}

test('Settings guards Escape, preserves failed saves for retry, and returns focus after saving', async ({ page }) => {
  await openSettings(page);
  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  const name = dialog.getByRole('textbox', { name: /^Device name/ });
  await name.fill('Retained settings draft');
  await page.keyboard.press('Escape');
  const confirmation = page.getByRole('alertdialog');
  await expect(confirmation).toContainText('Save settings before closing?');
  await confirmation.getByRole('button', { name: 'Keep editing' }).click();
  await expect(name).toHaveValue('Retained settings draft');
  let rejectSave = true;
  const writes: unknown[] = [];
  await page.route('**/api/system/settings', async route => {
    if (route.request().method() !== 'PUT') return route.fallback();
    const settings = route.request().postDataJSON();
    writes.push(settings);
    await route.fulfill(rejectSave
      ? { status: 500, json: { message: 'Settings could not be saved.' } }
      : { json: { settings, appDefaults: { message: 'Settings saved.', updatedApps: 0 } } });
  });
  await page.keyboard.press('Escape');
  await confirmation.getByRole('button', { name: 'Save and close', exact: true }).click();
  await expect(confirmation).toBeVisible();
  await expect(confirmation.locator('[data-sonner-toast]')).toContainText('Settings could not be saved.');
  await confirmation.getByRole('button', { name: 'Keep editing' }).click();
  await expect(dialog.getByText('Save failed', { exact: true })).toBeVisible();
  await expect(name).toHaveValue('Retained settings draft');
  rejectSave = false;
  await page.keyboard.press('Escape');
  await confirmation.getByRole('button', { name: 'Save and close', exact: true }).click();
  await expect(dialog).toHaveCount(0);
  expect(writes).toHaveLength(2);
  expect(writes[1]).toEqual(writes[0]);
  await expect(page.getByRole('button', { name: 'Open settings' })).toBeFocused();
});

test('Settings workbench keeps a fixed dialog while only its workspace scrolls', async ({ page }) => {
  await openSettings(page);

  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  const workspace = dialog.getByRole('region', { name: 'Settings workspace' });
  const initialBounds = await dialog.boundingBox();

  expect(initialBounds, 'settings dialog should be rendered').not.toBeNull();
  expect(initialBounds!.height, 'desktop settings workbench should use its fixed height').toBeCloseTo(608, 0);
  await expect(workspace).toBeVisible();

  await dialog.getByRole('button', { name: /Advanced.*Host details/i }).click();
  const advancedBounds = await dialog.boundingBox();
  expect(advancedBounds!.height, 'changing categories must not resize the dialog').toBeCloseTo(initialBounds!.height, 0);

  const workspaceMetrics = await workspace.evaluate((element) => ({ clientHeight: element.clientHeight, scrollHeight: element.scrollHeight }));
  expect(workspaceMetrics.scrollHeight).toBeGreaterThan(workspaceMetrics.clientHeight);
  await workspace.evaluate((element) => { element.scrollTop = element.scrollHeight; });
  await expect(dialog.getByRole('button', { name: /Save changes/i })).toBeVisible();
});

test('Settings workbench uses the same guarded close flow for backdrop and close control', async ({ page }) => {
  await openSettings(page);

  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await dialog.getByRole('textbox', { name: 'Device name' }).fill('Fixture Home Server updated');
  await expect(dialog.getByText('Unsaved changes', { exact: true })).toBeVisible();

  const bounds = await dialog.boundingBox();
  expect(bounds, 'settings dialog should be rendered').not.toBeNull();
  await page.mouse.click(bounds!.x - 8, bounds!.y + bounds!.height / 2);
  const confirmation = page.getByRole('alertdialog');
  await expect(confirmation).toContainText('Save settings before closing?');
  await expectActionsWithinDialog(confirmation);
  await page.getByRole('button', { name: 'Keep editing' }).click();
  await expect(dialog).toBeVisible();

  await dialog.getByRole('button', { name: 'Close settings' }).click();
  await expect(page.getByRole('alertdialog')).toContainText('Save settings before closing?');
  await page.getByRole('button', { name: 'Discard changes' }).click();
  await expect(dialog).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Open settings' })).toBeFocused();

  await page.getByRole('button', { name: 'Open settings' }).click();
  const cleanDialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await expect(cleanDialog.getByRole('textbox', { name: 'Device name' })).not.toHaveValue('Fixture Home Server updated');
  const cleanBounds = await cleanDialog.boundingBox();
  expect(cleanBounds, 'settings dialog should reopen').not.toBeNull();
  await page.mouse.click(cleanBounds!.x - 8, cleanBounds!.y + cleanBounds!.height / 2);
  await expect(cleanDialog).toHaveCount(0);
});

test('Settings does not expose appliance update controls', async ({ page }) => {
  await openSettings(page);

  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await expect(dialog.getByRole('heading', { name: 'General', exact: true }).last()).toBeVisible();
  await expect(dialog.getByText(/software updates/i)).toHaveCount(0);
  await expect(dialog.getByRole('button', { name: 'Update now', exact: true })).toHaveCount(0);
  await expect(dialog.locator('input[type="file"]')).toHaveCount(0);
  await expect(dialog.getByText(/INSTALL-AUTARK-OS/)).toHaveCount(0);
});

test('Settings directs owners to Backups and Storage without offering schedules or drive changes', async ({ page }) => {
  await openSettings(page);
  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  await dialog.getByRole('button', { name: /^Backups/ }).click();
  await expect(dialog.getByText(/schedule regular backups/)).toBeVisible();
  await expect(dialog.getByText(/Each backup keeps/)).toBeVisible();
  await expect(dialog.getByRole('link', { name: /Open Backups/ })).toHaveAttribute('href', '/backups');
  await expect(dialog.getByRole('link', { name: /Open Storage/ })).toHaveAttribute('href', '/storage');
  await expect(dialog.getByText(/Backup frequency|Automatic backups|Manage location|App drive|Backup location/)).toHaveCount(0);
  await expect(dialog.getByRole('button', { name: 'Save changes' })).toBeDisabled();
});

test('Settings keeps drafts until leaving for Backups is confirmed', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.goto('/settings');
  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  const name = dialog.getByRole('textbox', { name: /^Device name/ });
  await name.fill('Kitchen server');
  await expect(dialog.getByText('Kitchen server', { exact: true })).toBeVisible();
  const openBackups = async () => {
    await dialog.getByRole('button', { name: /^Backups/ }).click();
    await dialog.getByRole('link', { name: 'Open Backups' }).click();
  };
  await openBackups();
  const confirmation = page.getByRole('alertdialog');
  await confirmation.getByRole('button', { name: 'Keep editing' }).click();
  await dialog.getByRole('button', { name: /^General/ }).click();
  await expect(name).toHaveValue('Kitchen server');
  await openBackups();
  await confirmation.getByRole('button', { name: 'Discard and leave' }).click();
  await expect(page).toHaveURL(/\/backups$/);
  await expect(dialog).toHaveCount(0);
  await expect(page.getByRole('region', { name: 'Backup explorer' })).toBeVisible();

  await page.getByRole('button', { name: 'Open settings' }).click();
  await openBackups();
  await expect(dialog).toHaveCount(0);
  await expect(page.getByRole('region', { name: 'Backup explorer' })).toBeVisible();
});

test('Settings keeps all categories and actions within a narrow screen', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.setViewportSize({ width: 320, height: 568 });
  await page.goto('/settings');
  const dialog = page.getByRole('dialog', { name: 'Autark-OS settings' });
  const workspace = dialog.getByRole('region', { name: 'Settings workspace' });
  for (const label of ['General', 'Apps', 'Network', 'Backups', 'Advanced']) {
    await dialog.getByRole('button', { name: new RegExp(`^${label}`) }).click();
    await expect(workspace.getByRole('heading', { name: label, exact: true }).first()).toBeVisible();
    expect(await workspace.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
    await expect(dialog.getByRole('button', { name: 'Save changes' })).toBeInViewport();
    await expect(dialog.getByRole('button', { name: 'Close settings' })).toBeInViewport();
  }
});

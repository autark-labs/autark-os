import { expect, test, type Page } from 'playwright/test';
import { applicationForProject, installMockApi } from './support/mockApi';

async function setup(page: Page) {
  await installMockApi(page, 'idle');
  const projects = ['Vaultwarden', 'Homebox', 'Mealie', 'Jellyfin'].map((name, i) => ({
    name, id: 'project-' + i, template: name.toLowerCase(), status: i === 2 ? 'Stopped' : 'Running',
    services: ['web'], images: ['example/web'], volumes: ['data'], address: '127.0.0.1', port: 18080 + i,
  }));
  const copies = Array.from({ length: 31 }, (_, i) => ({
    id: 'copy-' + i, projectId: i === 30 ? 'project-old' : 'project-0', name: i === 30 ? 'Removed' : 'Vaultwarden',
    created: new Date(2026, 0, i + 1, 15, 30).toISOString(), bytes: 100000 * (i + 1),
  }));
  const requests: { method: string; url: string; body: unknown }[] = [];
  await page.route('**/api/discover/projects', route => route.fulfill({ json: projects.map(app => ({ ...app, id: app.template })) }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: { updatedAt: new Date().toISOString(), applications: projects.map(applicationForProject) } }));
  await page.route('**/api/backups', route => route.fulfill({ json: [...copies].reverse() }));
  await page.route('**/api/backups/**', route => {
    const request = route.request();
    const url = request.url().split('/api/backups/')[1];
    if (url === 'schedule' || url === 'sets') return route.fallback();
    requests.push({ url, method: request.method(), body: request.postDataJSON() });
    if (url.startsWith('projects/')) {
      const app = projects.find(project => project.id === url.slice(9))!;
      copies.push({ id: 'copy-' + copies.length, projectId: app.id, name: app.name, bytes: 999, created: new Date().toISOString() });
    }
    if (request.method() === 'DELETE') copies.splice(copies.findIndex(copy => url.startsWith(copy.id + '?')), 1);
    return route.fulfill({ json: {
      jobId: 'job-' + requests.length, type: url.endsWith('/restore') ? 'backup_restore' : 'backup',
      subjectId: 'project-0', status: 'succeeded', steps: [{ id: request.method() === 'DELETE' ? 'delete-backup' : 'backup' }],
      updatedAt: new Date().toISOString(), createdAt: new Date().toISOString(),
    } });
  });
  return requests;
}

test('native app history survives repeated backups and supports both restore targets and single-copy deletion', async ({ page }) => {
  const requests = await setup(page);
  await page.goto('/backups?app=project-0');
  const rows = page.locator('.backup-item');
  await expect(rows).toHaveCount(30);
  await expect(rows.first()).toContainText('Latest');
  await expect(rows.last()).toContainText('Earlier');
  const dialog = page.getByRole('dialog');
  for (const count of [31, 32]) {
    await page.getByRole('button', { name: 'Back up now' }).click();
    await expect(dialog).toContainText('restart it automatically');
    await expect(dialog.locator('input')).toHaveCount(0);
    await dialog.getByRole('button', { name: 'Back up', exact: true }).click();
    await expect(rows).toHaveCount(count);
  }
  await page.getByRole('button', { name: 'Grid view' }).click();
  await rows.last().click();
  await page.getByRole('button', { name: 'Restore app', exact: true }).click();
  await expect(dialog).toContainText('safety copy');
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  expect(requests).toHaveLength(2);
  await page.getByRole('button', { name: 'Restore app', exact: true }).click();
  await dialog.getByRole('button', { name: 'Replace and restore' }).click();
  await expect(dialog).toHaveCount(0);
  expect(requests.at(-1)).toEqual({ url: 'copy-0/restore', method: 'POST', body: { replace: true, confirmed: true } });
  await page.getByRole('button', { name: 'Restore as new app' }).click();
  await dialog.getByRole('button', { name: 'Restore as new app' }).click();
  await expect(dialog).toHaveCount(0);
  expect(requests.at(-1)?.body).toMatchObject({ replace: false });
  await page.getByRole('button', { name: 'Delete backup' }).click();
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  await expect(rows).toHaveCount(32);
  await page.getByRole('button', { name: 'Delete backup' }).click();
  await dialog.getByRole('button', { name: 'Delete backup' }).click();
  await expect(rows).toHaveCount(31);
  expect(requests.at(-1)).toMatchObject({ url: 'copy-0?confirmed=true', method: 'DELETE' });
});

test('My Apps and the explorer use the same local backups', async ({ page }) => {
  const requests = await setup(page);
  await page.goto('/apps?focus=managed:project-2');
  const dialog = page.getByRole('dialog');
  await dialog.getByText('Backups', { exact: true }).click();
  await expect(dialog).toContainText('stay stopped');
  await dialog.getByRole('button', { name: 'Back up now' }).click();
  await dialog.getByRole('link', { name: 'View backups (1)' }).click();
  await expect(page).toHaveURL(/backups\?app=project-2/);
  await expect(page.locator('.backup-item')).toHaveCount(1);
  expect(requests[0]).toEqual({ url: 'projects/project-2', method: 'POST', body: {} });
});

for (const width of [320, 390, 1024, 1366]) {
  test('recover a removed app and navigate backup folders at ' + width, async ({ page }) => {
    await setup(page);
    await page.setViewportSize({ width, height: 830 });
    await page.goto('/backups');
    await expect(page.locator('.backup-item')).toHaveCount(34);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    if (width < 768) await page.getByRole('button', { name: 'Browse folders' }).click();
    await page.getByRole('navigation', { name: 'Backup folders' }).getByRole('button', { name: /Removed/ }).click();
    await expect(page.locator('.backup-item')).toHaveCount(1);
    await page.locator('.backup-item').click();
    await expect(page.getByRole('button', { name: 'Restore app', exact: true })).toHaveCount(0);
    await page.getByRole('button', { name: 'Restore as new app' }).click();
    await expect(page.getByRole('dialog')).toContainText('Existing apps stay untouched');
    await expect(page.getByRole('dialog').locator('input')).toHaveCount(0);
  });
}

test('a queued backup appears on completion without a reload', async ({ page }) => {
  await setup(page);
  let job: { status: string; type: string; subjectId: string; jobId: string; steps: unknown[] } | undefined;
  await page.route('**/api/jobs', route => route.fulfill({ json: job ? [job] : [] }));
  await page.route('**/api/backups', route => route.fulfill({ json: job?.status === 'succeeded' ? [
    { id: 'copy-latest', projectId: job.subjectId, name: 'Jellyfin', created: new Date().toISOString(), bytes: 100 },
  ] : [] }));
  await page.route('**/api/backups/projects/project-3', route => {
    job = { status: 'queued', jobId: 'backup-example', type: 'backup', subjectId: 'project-3',
      steps: [{ id: 'backup', label: 'Back up Jellyfin', status: 'pending' }] };
    return route.fulfill({ json: job });
  });
  await page.goto('/backups?app=project-3');
  await page.getByRole('button', { name: 'Back up Jellyfin' }).click();
  await expect(page.getByRole('button', { name: 'Back up now' })).toBeDisabled();
  job!.status = 'succeeded';
  await expect(page.locator('.backup-item')).toContainText('Latest', { timeout: 6000 });
  await expect(page.getByRole('button', { name: 'Back up now' })).toBeEnabled();
});

for (const width of [320, 1366]) {
  test('schedule selected apps, change retention and turn off automatic backups at ' + width, async ({ page }) => {
    await setup(page);
    await page.setViewportSize({ width, height: 760 });
    const config = {
      plan: null, nextRun: null, drive: 'internal', location: 'This server',
      drives: [{ identity: 'usb', label: 'Archive', path: '/media/archive', usableBytes: 15000000000 }],
    };
    const saves: unknown[] = [];
    await page.route('**/api/backups/schedule', route => {
      const req = route.request();
      if (req.method() === 'PUT') {
        const update = req.postDataJSON();
        saves.push(update);
        Object.assign(config, { plan: update.plan, nextRun: update.plan.enabled ? '2099-07-02T02:00:00Z' : null });
        if (update.changeDriveTo) Object.assign(config, { location: 'Archive', drive: '/media/archive' });
      }
      return route.fulfill({ json: config });
    });
    await page.goto('/backups');
    const open = page.getByRole('button', { name: 'Schedule', exact: true });
    await open.click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('button', { name: 'Save schedule' })).toBeDisabled();
    await dialog.getByRole('button', { name: 'Select all' }).click();
    await expect(dialog.getByText(/Choose apps · 4 selected/)).toBeVisible();
    await expect(dialog.getByRole('checkbox', { name: 'Homebox' })).toBeChecked();
    await dialog.getByRole('button', { name: 'Clear selection' }).click();
    await dialog.getByRole('checkbox', { name: 'Homebox' }).click();
    await dialog.getByLabel('Frequency').selectOption('weekly');
    await dialog.getByLabel('Day of week').selectOption('3');
    await dialog.getByLabel('Backup time').fill('03:15');
    await dialog.getByLabel('Keep scheduled copies').selectOption('count');
    await dialog.getByLabel('Retention limit').fill('4');
    await dialog.getByLabel('Drive for all backups').selectOption('usb');
    await expect(dialog).toContainText('Previous copies stay on the original drive');
    await expect(dialog).toContainText('Manual and safety copies are always kept');
    expect(await dialog.locator('.project-scroll').evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
    await dialog.getByRole('button', { name: 'Save schedule' }).click();
    await expect(page.getByText(/Next backup · .*Archive/)).toBeVisible();
    expect(saves[0]).toMatchObject({ changeDriveTo: 'usb', plan: { projectIds: ['project-1'], frequency: 'weekly',
      weekday: 3, time: '03:15', zone: 'America/Chicago', retention: 'count', limit: 4 } });
    await open.click();
    await expect(dialog.getByRole('checkbox', { name: 'Homebox' })).toBeChecked();
    await dialog.getByLabel('Frequency').selectOption('hourly');
    await dialog.getByLabel('Minute of the hour').selectOption('35');
    await dialog.getByLabel('Keep scheduled copies').selectOption('days');
    await dialog.getByRole('button', { name: 'Save schedule' }).click();
    await expect(dialog).toHaveCount(0);
    expect(saves[1]).toMatchObject({ changeDriveTo: null, plan: { frequency: 'hourly', time: '03:35', retention: 'days' } });
    await open.click();
    await dialog.getByRole('checkbox', { name: 'Automatic backups' }).click();
    await dialog.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByText(/Next backup ·/)).toHaveCount(0);
    expect(saves[2]).toMatchObject({ plan: { enabled: false } });
  });
}

test('an unavailable drive leaves the schedule and recent results accessible', async ({ page }) => {
  await setup(page);
  await page.route('**/api/backups', route => route.fulfill({ status: 400, json: { message: 'Drive unavailable' } }));
  await page.route('**/api/backups/schedule', route => route.fulfill({ json: {
    plan: null, nextRun: null, drive: '/mnt/save', location: 'Backup drive', drives: [], warning: 'Reconnect the backup drive',
  } }));
  await page.route('**/api/jobs', route => route.fulfill({ json: [{
    type: 'backup', status: 'failed', subjectId: 'project-0', jobId: 'job-1', updatedAt: new Date().toISOString(),
    steps: [{ id: 'scheduled-backup', label: 'Scheduled backup · Vaultwarden' }], error: { message: 'Storage disconnected' },
  }] }));
  await page.goto('/backups');
  await expect(page.getByText('Reconnect the backup drive')).toBeVisible();
  await page.getByRole('button', { name: 'Schedule' }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('Storage disconnected');
  await dialog.getByLabel('Drive for all backups').selectOption('internal');
  await expect(dialog).toContainText('Previous copies stay on the original drive');
});

test('complete schedule includes future apps and stores no fixed selection', async ({ page }) => {
  await setup(page);
  const saves: unknown[] = [];
  await page.route('**/api/backups/schedule', route => {
    if (route.request().method() === 'PUT') saves.push(route.request().postDataJSON());
    return route.fulfill({ json: { plan: null, nextRun: null, drive: 'internal', location: 'This server', drives: [] } });
  });
  await page.goto('/backups');
  await page.getByRole('button', { name: 'Schedule' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: 'Select all' }).click();
  await dialog.getByLabel('What to back up').selectOption('complete');
  await expect(dialog).toContainText('every app installed at the time');
  await expect(dialog.getByRole('checkbox', { name: 'Homebox' })).toHaveCount(0);
  await dialog.getByLabel('Keep scheduled copies').selectOption('count');
  await expect(dialog).toContainText('scheduled sets and their app copies');
  await dialog.getByRole('button', { name: 'Save schedule' }).click();
  await expect(dialog).toHaveCount(0);
  expect(saves[0]).toMatchObject({ plan: { complete: true, projectIds: [], retention: 'count' } });
});

async function completeFixtures(page: Page, clean: boolean) {
  await setup(page);
  if (clean) await page.route('**/api/application-state*', route =>
    route.fulfill({ json: { updatedAt: new Date().toISOString(), applications: [] } }));
  const writes: string[] = [];
  const saved = { app: { id: 'project-0', name: 'Vaultwarden', access: 'lan', port: 18080, running: true }, copyId: 'copy-15', problem: null };
  const missing = { app: { id: 'project-1', name: 'Homebox', access: 'server', port: 18081, running: false }, copyId: null, problem: 'Copy missing' };
  await page.route('**/api/backups/sets**', route => {
    const request = route.request();
    if (request.method() === 'GET') return route.fulfill({ json: [
      { id: 'set-2', created: new Date().toISOString(), scheduled: false, complete: false, members: [saved, missing] },
      { id: 'set-1', created: new Date().toISOString(), scheduled: true, complete: true, members: [saved] },
    ] });
    writes.push(request.method() + ' ' + request.url().split('/api/backups/')[1]);
    return route.fulfill({ json: {
      jobId: 'job-set-' + writes.length, type: 'backup', subjectId: 'autark-all-projects', status: 'succeeded',
      steps: [{ id: 'complete-backup' }], updatedAt: new Date().toISOString(), createdAt: new Date().toISOString(),
    } });
  });
  await page.goto('/backups');
  await page.getByRole('button', { name: 'Complete backups' }).click();
  return writes;
}

test('complete backup reuses the app copy, explains missing members and requires confirmation to delete', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 810 });
  const writes = await completeFixtures(page, false);
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: /Incomplete/ }).click();
  await expect(dialog).toContainText('Copy missing');
  await expect(dialog.getByRole('button', { name: 'Restore Autark-OS' })).toHaveCount(0);
  await dialog.getByRole('button', { name: /Vaultwarden/ }).click();
  await expect(dialog).toContainText('Vaultwarden');
  await dialog.getByRole('button', { name: 'Restore as new app' }).click();
  await expect(dialog).toContainText('Copy copy-15');
  await dialog.getByRole('button', { name: 'Restore as new app' }).click();
  await expect(dialog).toHaveCount(0);
  await page.getByRole('button', { name: 'Complete backups' }).click();
  await dialog.getByRole('button', { name: /Scheduled/ }).click();
  await expect(dialog).toContainText('requires a clean installation');
  await dialog.getByRole('button', { name: 'Delete set' }).click();
  await expect(dialog).toContainText('permanently deletes');
  expect(writes).toEqual([]);
  await dialog.getByRole('button', { name: 'Delete set and copies' }).click();
  await expect(dialog).toHaveCount(0);
  await page.getByRole('button', { name: 'Complete backups' }).click();
  await dialog.getByRole('button', { name: 'Run complete backup' }).click();
  await expect(dialog).toHaveCount(0);
  expect(writes).toEqual(['DELETE sets/set-1?confirmed=true', 'POST sets']);
});

test('whole restore previews access and requires a clean installation and confirmation', async ({ page }) => {
  const writes = await completeFixtures(page, true);
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: /Scheduled/ }).click();
  await dialog.getByRole('button', { name: 'Restore Autark-OS' }).click();
  await expect(dialog).toContainText('Running · Local network · 18080');
  await expect(dialog).toContainText('current admin login');
  expect(writes).toEqual([]);
  await dialog.getByRole('button', { name: 'Restore settings and apps' }).click();
  await expect(dialog).toHaveCount(0);
  expect(writes).toEqual(['POST sets/set-1/restore']);
});

async function checkUnavailableNotice(page: Page, label: string, guidance: RegExp) {
  const trigger = page.getByRole('button', { name: label });
  await trigger.press('Enter');
  const notice = page.locator('[data-slot="popover-content"]');
  await expect(notice).toContainText(guidance);
  await notice.evaluate(async element => { await Promise.all(element.getAnimations().map(animation => animation.finished)); });
  await page.keyboard.press('Escape');
  await expect(notice).toBeHidden();
  await expect(trigger).toBeFocused();
}

test('a damaged copy does not block a healthy restore or inflate coverage on mobile', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 830 });
  const writes = await setup(page);
  const copy = { id: 'intact', projectId: 'project-1', name: 'Homebox', bytes: 8192, created: new Date().toISOString() };
  await page.route('**/api/backups', route => route.fulfill({ headers: { 'X-Autark-Unavailable': '2' }, json: [copy] }));
  await page.goto('/backups');
  await expect(page.getByText('1 of 4 apps backed up')).toBeVisible();
  await expect(page.locator('.backup-item').filter({ hasText: 'No backup' })).toHaveCount(3);
  await checkUnavailableNotice(page, '2 copies unavailable', /Check the backup drive, then/);
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.locator('.backup-item').filter({ hasText: 'Homebox' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: 'Restore as new app' }).click();
  await dialog.getByRole('button', { name: 'Restore as new app' }).click();
  await expect(dialog).toHaveCount(0);
  expect(writes.at(-1)?.url).toEqual('intact/restore');
});

test('unreadable records are distinct from an empty drive, and a new backup stays possible', async ({ page }) => {
  await setup(page);
  const unavailable = { headers: { 'X-Autark-Unavailable': '1' }, json: [] };
  await page.route('**/api/backups', route => route.fulfill(unavailable));
  await page.route('**/api/backups/sets', route => route.fulfill(unavailable));
  await page.goto('/backups');
  await expect(page.getByText('0 of 4 apps backed up')).toBeVisible();
  await expect(page.getByRole('button', { name: '1 copy unavailable' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'New backup' })).toBeEnabled();
  await page.getByRole('button', { name: 'Complete backups' }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).not.toContainText('No complete backups on this drive yet');
  await checkUnavailableNotice(page, '1 set unavailable', /Autark could not read every set/);
  await expect(dialog.getByRole('button', { name: 'Run complete backup' })).toBeEnabled();
});

test('a low-space recovery drive offers restores while actions that need a new copy stay blocked', async ({ page }) => {
  await setup(page);
  const drive = { identity: 'usb', label: 'Recovery', path: '/mnt/recovery', usableBytes: 500, restoreOnly: true };
  const warning = 'Free space for new backups or safety copies.';
  let selected = false;
  await page.route('**/api/backups/schedule', route => {
    if (route.request().method() === 'PUT') {
      expect(route.request().postDataJSON().changeDriveTo).toBe('usb');
      selected = true;
    }
    return route.fulfill({ json: {
      drive: selected ? drive.path : 'internal', location: selected ? drive.label : 'This server',
      drives: [drive], plan: null, nextRun: null, warning: selected ? warning : null,
    } });
  });
  await page.goto('/backups?app=project-0');
  const dialog = page.getByRole('dialog');
  await page.getByRole('button', { name: 'Schedule', exact: true }).click();
  await dialog.getByLabel('Drive for all backups').selectOption('usb');
  await expect(dialog).toContainText('Recovery only');
  await expect(dialog).toContainText('Restore saved copies now');
  await dialog.getByRole('checkbox', { name: 'Automatic backups' }).click();
  await dialog.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('button', { name: 'Back up now' })).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Restore app', exact: true })).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Restore as new app' })).toBeEnabled();
  await page.getByRole('button', { name: 'Complete backups' }).click();
  await expect(dialog.getByRole('button', { name: 'Run complete backup' })).toBeDisabled();
  await expect(dialog).toContainText(warning);
  await page.goto('/apps?focus=managed:project-0');
  await dialog.getByText('Backups', { exact: true }).click();
  await expect(dialog.getByRole('button', { name: 'Back up now' })).toBeDisabled();
  await expect(dialog).toContainText(warning);
});

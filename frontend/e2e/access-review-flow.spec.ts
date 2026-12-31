import { expect, test } from 'playwright/test';
import { applicationForProject, installMockApi } from './support/mockApi';

const app = { id: 'project-test', name: 'Homebox', status: 'Running', port: 18080, address: '192.168.1.2', template: 'homebox', services: ['inventory · running'], images: ['homebox'], volumes: ['data'] };

async function board(page: import('playwright/test').Page, projects: (Parameters<typeof applicationForProject>[0] & { template?: string })[], stale = false) {
  await installMockApi(page, 'ready');
  await page.route('**/api/jobs', route => route.fulfill({ json: [] }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    applications: projects.map(applicationForProject), stale, updatedAt: new Date().toISOString(), refreshStatus: stale ? 'stale' : 'idle',
  } }));
}

test('drag reviews access inline, cancellation changes nothing and approval submits the exact review', async ({ page }) => {
  const project = { ...app, ownerManaged: true };
  await board(page, [project]);
  let submissions = 0;
  await page.route('**/project-test/access-preview', route => {
    expect(route.request().postDataJSON()).toEqual({ from: 'lan', to: 'server', stopped: false });
    return route.fulfill({ json: { id: 'review1', address: 'http://127.0.0.1:18080', manageYaml: true } });
  });
  await page.route('**/project-test/redeploy', route => {
    expect(route.request().postDataJSON()).toEqual({ reviewId: 'review1', approved: true, manageYaml: true });
    submissions++;
    project.address = '127.0.0.1';
    return route.fulfill({ json: { jobId: 'access-job', subjectId: app.id, type: 'save_app_settings', status: 'succeeded', steps: [] } });
  });
  await page.goto('/access');
  const card = page.getByRole('article', { name: 'Homebox' });
  const target = page.getByRole('region', { name: 'This server' });
  await card.dragTo(target);
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(target.getByText('http://127.0.0.1:18080')).toBeVisible();
  await target.getByRole('button', { name: 'Cancel' }).click();
  expect(submissions).toBe(0);
  await expect(page.getByRole('region', { name: 'Home network' }).getByRole('article')).toBeVisible();
  await card.dragTo(target);
  await target.getByRole('button', { name: 'Apply change' }).click();
  await expect(target.getByRole('article')).toBeVisible();
  expect(submissions).toBe(1);
});

test('phone and keyboard can review stopped apps, and blocked Tailscale changes never submit', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await board(page, [{ ...app, status: 'Stopped' }, { ...app, id: 'project-worker', name: 'Worker', port: 0 }]);
  await page.route('**/project-test/access-preview', route => {
    expect(route.request().postDataJSON()).toEqual({ from: 'lan', to: 'private', stopped: true });
    return route.fulfill({ status: 400, json: { message: 'Connect Tailscale first.' } });
  });
  await page.goto('/access');
  const trigger = page.getByRole('button', { name: 'Change access for Homebox' });
  await trigger.press('Enter');
  await page.getByRole('article').getByRole('button', { name: 'Tailscale', exact: true }).press('Enter');
  await expect(page.getByText('Connect Tailscale first.')).toBeVisible();
  await expect(page.getByText(/stays stopped/)).toBeVisible();
  await expect(page.getByRole('button', { name: 'Apply change' })).toBeDisabled();
  await page.keyboard.press('Escape');
  await expect(trigger).toBeFocused();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await page.getByRole('tab', { name: 'Other services' }).click();
  await expect(page.getByText('Worker')).toBeVisible();
  await expect(page.locator('[draggable=true]')).toHaveCount(0);
});

test('stale inventory prevents moves and unverified private links have no open button', async ({ page }) => {
  await board(page, [{ ...app, privateAccess: true, privateUrl: null, accessIssue: 'Check the link.' }], true);
  await page.goto('/access');
  const lane = page.getByRole('region', { name: 'Tailscale', exact: true });
  await expect(lane.getByText('Check the link.')).toBeVisible();
  await expect(lane.getByRole('article')).toHaveAttribute('draggable', 'false');
  await expect(lane.getByRole('link')).toHaveCount(0);
  await lane.getByRole('button', { name: 'Change access for Homebox' }).click();
  await expect(lane.getByText('Refresh app status first.')).toBeVisible();
});

test('empty Access offers Discover and no phantom apps', async ({ page }) => {
  await board(page, []);
  await page.goto('/access');
  await expect(page.getByRole('link', { name: 'Browse Discover' })).toHaveAttribute('href', '/discover');
  await expect(page.getByRole('article')).toHaveCount(0);
});

test('Access partial diagnostics and device failures are unavailable, never healthy empty content', async ({ page }) => {
  await installMockApi(page, 'ready');
  await page.route('**/api/network/diagnostics', route => route.fulfill({ status: 503, json: { message: 'Diagnostics unavailable' } }));
  await page.route('**/api/network/tailscale/devices', route => route.fulfill({ status: 503, json: { message: 'Devices unavailable' } }));
  await page.goto('/access?tab=issues');
  await expect(page.getByText('Issue checks unavailable', { exact: true })).toBeVisible();
  await expect(page.getByText('No network issues found', { exact: true })).toHaveCount(0);
  await page.getByRole('tab', { name: 'Devices', exact: true }).click();
  await expect(page.getByText('Device list unavailable', { exact: true })).toBeVisible();
  await expect(page.getByText('Connected, waiting for peer details', { exact: true })).toHaveCount(0);
});

test('One app issue opens that app and signed-out header reaches host-specific guide', async ({ page }) => {
  await installMockApi(page, 'ready');
  await page.route('**/api/network/tailscale/status', route => route.fulfill({ json: { installed: true, connected: false, state: 'NeedsLogin', deviceName: 'fixture-server', dnsName: '', tailnetIps: [] } }));
  await page.route('**/api/network/diagnostics', route => route.fulfill({ json: { status: 'warning', headline: 'Check links', checks: [], appChecks: [{ id: 'serve-project-example', label: 'Vaultwarden private link', status: 'warning', message: 'Mapping missing' }] } }));
  await page.route('**/api/network/private-access/reconciliation', route => route.fulfill({ json: { apps: [{ appId: 'project-example', appName: 'Vaultwarden', status: 'missing', message: 'Mapping missing' }], staleMappings: [] } }));
  await page.route('**/api/network/tailscale/connect-guide', route => route.fulfill({ json: { headline: 'Connect fixture-server', summary: 'Enroll this server', steps: ['Authenticate this host.'], enrollmentUrl: 'https://login.tailscale.com/a/fixture-host', installUrl: 'https://tailscale.com/download', connectCommand: 'sudo tailscale up' } }));
  await page.goto('/access?tab=issues');
  await expect(page.getByText('Mapping missing', { exact: true })).toHaveCount(1);
  await page.getByRole('button', { name: 'Review app', exact: true }).click();
  await expect(page).toHaveURL(/focus=managed%3Aproject-example.*panel=manage/);
  await expect(page.getByRole('dialog', { name: /Vaultwarden/ })).toBeVisible();
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'Tailscale: Not signed in', exact: true }).click();
  await page.getByRole('link', { name: 'Enable private access', exact: true }).click();
  await expect(page).toHaveURL(/tab=advanced/);
  await page.keyboard.press('Escape');
  await expect(page.getByRole('link', { name: 'Sign in to Tailscale', exact: true })).toHaveAttribute('href', 'https://login.tailscale.com/a/fixture-host');
});

test('Missing readiness evidence never claims DNS, certificate, or Serve readiness', async ({ page }) => {
  await installMockApi(page, 'ready');
  await page.route('**/api/network/tailscale/status', route => route.fulfill({ json: { installed: true, connected: true, state: 'Running', deviceName: 'fixture-server', dnsName: 'fixture.ts.net', tailnetIps: [] } }));
  await page.goto('/access');
  await page.getByRole('button', { name: 'Tailscale: Signed in', exact: true }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('MagicDNS unavailable');
  await expect(dialog).toContainText('HTTPS certificate support unavailable');
  await expect(dialog).toContainText('Serve readiness unavailable');
});

test('Setup-now finishes at this host connection guide', async ({ page }) => {
  await installMockApi(page, 'onboarding');
  await page.goto('/setup');
  const state = await page.evaluate(async () => (await fetch('/api/system/onboarding')).json());
  state.currentStep = 5;
  state.privateAccessChoice = 'setup-now';
  state.tailscaleConnected = false;
  state.doctor.readiness.canCompleteOnboarding = true;
  state.doctor.readiness.finishAnywayRequiresAdvanced = false;
  await page.route('**/api/system/onboarding', route => route.fulfill({ json: state }));
  await page.route('**/api/system/onboarding/complete', route => {
    state.status = 'complete';
    return route.fulfill({ json: state });
  });
  await page.reload();
  await page.getByRole('button', { name: 'Finish setup', exact: true }).click();
  await expect(page).toHaveURL(/\/access\?tab=advanced$/);
  await expect(page.getByRole('tab', { name: 'Tailscale setup', exact: true })).toHaveAttribute('data-state', 'active');
});

test('Connected Tailscale with unsupported HTTPS keeps one waiting app issue and its host-guide remedy', async ({ page }) => {
  await installMockApi(page, 'ready');
  await page.goto('/access');
  await page.route('**/api/network/tailscale/status', route => route.fulfill({ json: { installed: true, connected: true, state: 'Running', magicDnsReady: true, httpsReady: false, serveReady: true, deviceName: 'fixture-server', dnsName: 'fixture.ts.net', tailnetIps: [] } }));
  const message = 'HTTPS certificates are not supported for this host.';
  await page.route('**/api/network/diagnostics', route => route.fulfill({ json: { status: 'warning', checks: [{ id: 'dns', label: 'MagicDNS', status: 'healthy' }, { id: 'private-apps', label: 'Private apps waiting', status: 'warning', message }], appChecks: [{ id: 'serve-project-example', label: 'Vaultwarden', status: 'neutral', message }] } }));
  await page.route('**/api/network/private-access/reconciliation', route => route.fulfill({ json: { apps: [{ appId: 'project-example', appName: 'Vaultwarden', status: 'waiting', message, actionLabel: 'Connect this server' }], staleMappings: [] } }));
  await page.goto('/access?tab=issues');
  await expect(page.getByText(message, { exact: true })).toHaveCount(1);
  await expect(page.getByText('No network issues found', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Review app', exact: true }).click();
  await expect(page).toHaveURL(/\/access\?tab=advanced$/);
  await expect(page.getByRole('heading', { name: 'Finish private-link setup', exact: true })).toBeVisible();
  await expect(page.getByRole('link', { name: 'DNS and HTTPS settings', exact: true })).toHaveAttribute('href', 'https://login.tailscale.com/admin/dns');
});

for (const width of [390, 1440]) {
  test(`guided private access survives reload and trusts only live status at ${width}px`, async ({ page }) => {
    await installMockApi(page, 'idle');
    await page.setViewportSize({ width, height: 844 });
    let submissions = 0;
    let status = 'missing';
    const job = () => ({
      type: 'prepare_private_access', subjectId: 'tailscale', jobId: 'prepare',
      status: status === 'running' ? 'running' : 'succeeded', steps: [],
      createdAt: '2026-12-22T10:00:00Z', updatedAt: '2026-12-22T10:00:01Z',
    });
    await page.route('**/api/network/tailscale/status', route => route.fulfill({ json: {
      installed: status !== 'missing', connected: status === 'ready', state: status,
      httpsReady: status === 'ready', magicDnsReady: status === 'ready', tailnetIps: [],
    } }));
    await page.route('**/api/network/tailscale/connect-guide', route => route.fulfill({ json: {
      headline: 'Connect Autark-OS to Tailscale', enrollmentUrl: status === 'login' ? 'https://login.tailscale.com/a/fixture' : null,
    } }));
    await page.route('**/api/jobs', route => route.fulfill({ json: submissions ? [job()] : [] }));
    await page.route('**/api/network/tailscale/enable', route => {
      expect(route.request().method()).toBe('POST');
      expect(route.request().postDataJSON()).toEqual({});
      submissions++;
      status = 'running';
      return route.fulfill({ json: job() });
    });
    await page.goto('/access');
    const enable = page.getByRole('button', { name: 'Enable private access', exact: true });
    await enable.click();
    await expect(page.getByText(/official Tailscale package source/)).toBeVisible();
    await expect(page.getByText(/move an app to Tailscale/)).toBeVisible();
    expect(submissions).toBe(0);
    await enable.focus();
    await page.keyboard.press('Enter');
    await expect(page.getByText(/Preparing Tailscale on this server/)).toBeVisible();
    await page.reload();
    await expect(page.getByText(/Preparing Tailscale on this server/)).toBeVisible();
    status = 'login';
    await expect(page.getByRole('link', { name: 'Sign in to Tailscale' })).toHaveAttribute('href', 'https://login.tailscale.com/a/fixture');
    status = 'needs_approval';
    await page.getByRole('button', { name: 'Refresh', exact: true }).click();
    await expect(page.getByRole('link', { name: 'Approve this server' })).toBeVisible();
    status = 'ready';
    await page.getByRole('button', { name: 'Refresh', exact: true }).click();
    await expect(page.getByText('Choose who can connect from the Apps tab.')).toBeVisible();
    await expect(enable).toHaveCount(0);
    expect(submissions).toBe(1);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  });
}

test('setup failure offers retry without displaying installer output', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route('**/api/network/tailscale/status', route => route.fulfill({ json: { installed: false, connected: false, state: 'not_installed' } }));
  await page.route('**/api/network/tailscale/enable', route => route.fulfill({ status: 503, json: { message: 'raw installer output' } }));
  await page.goto('/access?tab=advanced');
  await page.getByRole('button', { name: 'Enable private access' }).click();
  await expect(page.getByText('Check Activity for a running setup before trying again.')).toBeVisible();
  await expect(page.getByText('raw installer output')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Try again', exact: true })).toBeEnabled();
});

test('Access shows all three audiences and safely opens only the verified private address', async ({ page }) => {
  await board(page, [
    app,
    { ...app, id: 'project-two', name: 'Jellyfin', address: '127.0.0.1', port: 18081, template: 'jellyfin' },
    { ...app, id: 'project-three', name: 'Mealie', address: '127.0.0.1', port: 18082, privateAccess: true,
      privateUrl: 'https://example.ts.net:18082', template: 'mealie' },
  ]);
  await page.goto('/access?tab=matrix&focus=managed%3Aproject-two');
  await expect(page.getByRole('button', { name: 'Change access for Jellyfin' })).toHaveAttribute('aria-expanded', 'true');
  await expect(page.getByRole('link', { name: 'Open Jellyfin' })).toHaveAttribute('href', 'http://127.0.0.1:18081');
  await expect(page.getByRole('link', { name: 'Open Mealie' })).toHaveAttribute('href', 'https://example.ts.net:18082');
  await page.getByRole('button', { name: 'Change access for Jellyfin' }).click();
  await page.getByRole('searchbox', { name: 'Search apps' }).fill('mealie');
  await expect(page.getByRole('article')).toHaveCount(1);
  await page.getByRole('tab', { name: 'Tailscale setup' }).click();
  await page.getByRole('link', { name: 'View connection checks in Diagnostics' }).click();
  await page.getByRole('button', { name: 'Connection checks', exact: true }).click();
  await expect(page.getByText('Host setup', { exact: true })).toBeVisible();
});

test('pending access jobs remain visible after reload without moving the card early', async ({ page }) => {
  await board(page, [app]);
  const job = { jobId: 'access-123', type: 'save_app_settings', subjectId: app.id, status: 'running', steps: [], currentStep: 'Change access for Homebox' };
  await page.route('**/api/jobs', route => route.fulfill({ json: [job] }));
  await page.route('**/api/jobs/access-123', route => route.fulfill({ json: job }));
  await page.goto('/access');
  const card = page.getByRole('region', { name: 'Home network' }).getByRole('article');
  await expect(card.getByText('Updating…')).toBeVisible();
  await page.reload();
  await expect(card.getByText('Updating…')).toBeVisible();
  await expect(card).toHaveAttribute('draggable', 'false');
});

test('one dual-access app has the same links on Access, Home and My Apps and can hide only its Home shortcut', async ({ page }) => {
  const privateUrl = 'https://server.example.ts.net:18080';
  const project = { ...app, audience: 'both', privateUrl, privateAccess: true, hiddenFromHome: false };
  await board(page, [project]);
  await page.route('**/api/application-state/project-test/home*', route => {
    const req = route.request();
    expect(req.method()).toBe('PUT');
    const query = new URL(req.url()).searchParams;
    expect(query.get('instanceId')).toBe(project.id);
    expect(query.get('visible')).toBe(String(project.hiddenFromHome));
    project.hiddenFromHome = !project.hiddenFromHome;
    return route.fulfill({ json: { updatedAt: new Date().toISOString(), applications: [applicationForProject(project)] } });
  });
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [
    { id: app.template, name: app.name, fields: [], category: 'Utilities', description: 'Track items' },
  ] }));
  await page.goto('/access');
  const card = page.getByRole('region', { name: 'Home network', exact: true }).getByRole('article');
  await expect(page.getByRole('article')).toHaveCount(1);
  await expect(card.getByRole('link', { name: 'Open Homebox · Home network' })).toHaveAttribute('href', 'http://192.168.1.2:18080');
  await expect(card.getByRole('link', { name: 'Open Homebox · Tailscale' })).toHaveAttribute('href', privateUrl);
  await expect(card.getByRole('button', { name: /Copy address/ })).toHaveCount(2);

  await page.goto('/home');
  await expect(page.getByRole('link', { name: 'Open Homebox' })).toHaveAttribute('href', privateUrl);
  await page.goto('/apps');
  await expect(page.getByText('Found on this server')).toHaveCount(0);
  await expect(page.getByRole('link', { name: 'Open', exact: true })).toHaveAttribute('href', privateUrl);
  await page.getByRole('link', { name: 'Manage Homebox' }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('link', { name: 'Open app', exact: true })).toHaveAttribute('href', privateUrl);
  await expect(dialog.getByRole('link', { name: /Home network/ })).toHaveAttribute('href', 'http://192.168.1.2:18080');
  await dialog.getByRole('button', { name: 'Hide from Home' }).click();
  await expect(dialog.getByRole('button', { name: 'Show on Home' })).toBeVisible();
  await page.goto('/home');
  await expect(page.getByText('No apps on Home')).toBeVisible();
  await expect(page.getByText('1 of 1 apps running')).toBeVisible();
  await page.goto('/discover');
  await page.getByRole('link', { name: 'Manage Homebox' }).first().click();
  await dialog.getByRole('button', { name: 'Show on Home' }).click();
  await expect(dialog.getByRole('button', { name: 'Hide from Home' })).toBeVisible();
});

test('dual access leaves LAN explicit when private access needs repair, and repair targets the managed ID', async ({ page }) => {
  await board(page, [{ ...app, audience: 'both', privateAccess: true, repairAvailable: true, accessIssue: 'Repair the private link.' }]);
  await page.route('**/project-test/repair', route => route.fulfill({
    json: { jobId: 'repair-job', subjectId: app.id, type: 'repair_app', status: 'succeeded', steps: [] },
  }));
  await page.goto('/apps');
  await expect(page.getByRole('link', { name: 'Open', exact: true })).toHaveCount(0);
  await page.getByRole('link', { name: 'Manage Homebox' }).click();
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByText('Repair the private link.')).toBeVisible();
  await expect(dialog.getByRole('link', { name: /Home network/ })).toHaveAttribute('href', 'http://192.168.1.2:18080');
  await expect(dialog.getByRole('link', { name: 'Open app', exact: true })).toHaveCount(0);
  await dialog.getByRole('button', { name: 'Repair', exact: true }).click();
  const repair = page.waitForRequest('**/api/discover/projects/project-test/repair');
  await dialog.getByRole('button', { name: 'Repair app', exact: true }).click();
  expect((await repair).method()).toBe('POST');
});

test('adding Tailscale alongside LAN is an explicit reviewed move before publication', async ({ page }) => {
  const project = { ...app, audience: 'lan', privateAccess: false, privateUrl: '' };
  await board(page, [project]);
  await page.route('**/project-test/access-preview', route => {
    expect(route.request().postDataJSON()).toEqual({ from: 'lan', to: 'both', stopped: false });
    return route.fulfill({ json: { id: 'dual', address: 'https://box.example.ts.net:18080', manageYaml: false } });
  });
  await page.route('**/project-test/redeploy', route => {
    expect(route.request().postDataJSON()).toEqual({ reviewId: 'dual', approved: true, manageYaml: false });
    project.audience = 'both';
    project.privateAccess = true;
    project.privateUrl = 'https://box.example.ts.net:18080';
    return route.fulfill({ json: { jobId: 'access-job', subjectId: app.id, type: 'save_app_settings', status: 'succeeded', steps: [] } });
  });
  await page.goto('/access');
  await page.getByRole('button', { name: 'Change access for Homebox' }).click();
  await page.getByRole('button', { name: 'Home network and Tailscale' }).click();
  await expect(page.getByRole('group', { name: 'Confirm access for Homebox' })).toContainText('Anyone on your home network');
  expect(project.privateAccess).toBe(false);
  await page.getByRole('button', { name: 'Apply change' }).click();
  await expect(page.getByRole('article')).toHaveCount(1);
  await expect(page.getByRole('article').getByRole('link')).toHaveCount(2);
});

test('automatic restart uses the saved per-app preference and keeps it on failed changes', async ({ page }) => {
  const project = { ...app, autoRepairEnabled: false };
  await board(page, [project]);
  await page.route('**/project-test/auto-repair', route => {
    const req = route.request();
    expect(req.method()).toBe('PUT');
    expect(req.postDataJSON()).toEqual({ enabled: !project.autoRepairEnabled });
    if (project.autoRepairEnabled) return route.fulfill({ status: 409, json: { message: 'App is busy.' } });
    project.autoRepairEnabled = true;
    return route.fulfill({ status: 204 });
  });
  await page.goto('/apps?focus=managed:project-test');
  const dialog = page.getByRole('dialog');
  const preference = dialog.getByRole('switch', { name: /Allow automatic restart/ });
  await expect(preference).not.toBeChecked();
  await expect(dialog.getByRole('button', { name: 'Repair', exact: true })).toHaveCount(0);
  await preference.click();
  await expect(preference).toBeChecked();
  await page.reload();
  await expect(preference).toBeChecked();
  await preference.click();
  await expect(dialog.getByRole('alert')).toContainText('App is busy.');
  await expect(preference).toBeChecked();
});

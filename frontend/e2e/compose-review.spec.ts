import { expect, test } from 'playwright/test';
import { applicationForProject, installMockApi, stabilizePage } from './support/mockApi';

const template = { id: 'test', name: 'Test app', category: 'Utilities', description: 'Organize receipts.', web: 'web', fields: [] };
const yaml = 'services:\n  web:\n    image: example/test\n';
const plan = { name: template.name, images: ['example/test'], volumes: ['data'], secrets: [], port: 18080, address: '127.0.0.1', yaml };
const review = { id: 'local', changes: [], plan, editableYaml: yaml };

for (const width of [320, 390, 1440]) {
  test('Discover controls and review stay in place at ' + width + 'px', async ({ page }) => {
    await installMockApi(page, 'idle');
    await page.setViewportSize({ width, height: 960 });
    let load!: () => void;
    let approve!: () => void;
    await page.route('**/api/network/tailscale/status', route => route.fulfill({ json: { connected: false } }));
    const catalog = new Promise<void>(resolve => { load = resolve; });
    const access = new Promise<void>(resolve => { approve = resolve; });
    await page.route('**/api/discover/projects', async route => {
      await catalog;
      await route.fulfill({ json: [template] });
    });
    await page.route('**/api/discover/projects/preview', async route => {
      const lan = route.request().postDataJSON().lan;
      if (lan) await access;
      await route.fulfill({ json: lan ? { ...review, id: 'lan', plan: { ...plan, address: '192.168.1.10' } } : review });
    });
    await page.goto('/discover');
    await stabilizePage(page);
    const search = page.getByRole('searchbox');
    await expect(search).toBeVisible();
    const position = await search.boundingBox();
    load();
    const setup = page.getByRole('button', { name: 'Set up Test app' });
    await expect(setup).toBeEnabled();
    expect(await search.boundingBox()).toEqual(position);
    await setup.click();
    const dialog = page.getByRole('dialog');
    const install = dialog.getByRole('button', { name: 'Install', exact: true });
    const lan = dialog.getByRole('radio', { name: /Home network/ });
    await expect(lan).toBeVisible();
    const bounds = await dialog.boundingBox();
    const positionBefore = await lan.boundingBox();
    await expect(dialog.getByRole('checkbox')).toHaveCount(0);
    await expect(dialog.getByRole('radio', { name: 'This server' })).toBeChecked();
    await expect(dialog.getByText(/Only this server/)).toBeVisible();
    await expect(dialog.getByText(/unencrypted/)).toHaveCount(0);
    await expect(dialog.getByRole('radio', { name: 'Tailscale' })).toBeDisabled();
    await expect(dialog.getByRole('link', { name: /Set up Tailscale/ })).toBeVisible();
    expect(await dialog.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
    await expect(install).toBeEnabled();
    expect(await dialog.boundingBox()).toEqual(bounds);
    await lan.focus();
    await page.keyboard.press('Space');
    await expect(install).toBeDisabled();
    expect(await dialog.boundingBox()).toEqual(bounds);
    expect(await lan.boundingBox()).toEqual(positionBefore);
    approve();
    await expect(dialog).toContainText('192.168.1.10');
    await expect(dialog.getByText(/unencrypted/)).toBeVisible();
    await expect(dialog.getByText(/Only this server/)).toHaveCount(0);
    await expect(install).toBeEnabled();
    expect(await dialog.boundingBox()).toEqual(bounds);
    expect(await lan.boundingBox()).toEqual(positionBefore);
    await expect(lan).toBeFocused();
    await expect(dialog.getByText('example/test', { exact: true })).toBeHidden();
    await dialog.getByText('Technical details').click();
    await expect(dialog.getByText('example/test', { exact: true })).toBeVisible();
  });
}

test('My Apps opens the installed Compose and approves only the reviewed project revision', async ({ page }) => {
  await installMockApi(page, 'idle');
  const project = { ...plan, id: 'project-test', template: template.id, status: 'Running', services: ['web'] };
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    updatedAt: new Date().toISOString(), applications: [applicationForProject(project)],
  } }));
  await page.route('**/project-test/settings', route => route.fulfill({ json: { revision: 'v1', name: plan.name, yaml, fields: [], port: plan.port, lan: false } }));
  const next = yaml.replace('example/test', 'example/test:2');
  await page.route('**/project-test/preview', route => {
    expect(route.request().postDataJSON()).toEqual({ name: plan.name, revision: 'v1', lan: false, yaml: next });
    return route.fulfill({ json: { ...review, id: 'revision-review', changes: ['web · image changed'], plan: { ...plan, yaml: next, ownerManaged: true } } });
  });
  await page.route('**/project-test/redeploy', route => route.fulfill({ status: 400, json: { message: 'Settings changed. Reopen this app.' } }));
  await page.goto('/apps?focus=managed:project-test');
  await page.getByRole('button', { name: 'Edit Compose' }).click();
  await expect(page.getByText(/guided settings form will be unavailable/)).toBeVisible();
  await page.getByRole('button', { name: 'Cancel', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Edit settings' })).toBeVisible();
  await page.getByRole('button', { name: 'Edit Compose' }).click();
  await expect(page.getByLabel('Compose YAML')).toHaveValue(yaml);
  await page.getByLabel('Compose YAML').fill(next);
  await page.getByRole('button', { name: 'Review', exact: true }).click();
  await expect(page.getByText('web · image changed')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Redeploy' })).toBeEnabled();
  await expect(page.getByRole('checkbox')).toHaveCount(0);
  await expect(page.getByText(/guided settings form will be unavailable/)).toBeVisible();
  const request = page.waitForRequest('**/project-test/redeploy');
  await page.getByRole('button', { name: 'Redeploy' }).click();
  expect((await request).postDataJSON()).toEqual({ reviewId: 'revision-review', approved: true, manageYaml: true });
  await expect(page.getByText(/Settings changed/)).toBeVisible();
});

test('management stays fixed and centers the expanded controls inside the panel', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.setViewportSize({ width: 390, height: 760 });
  const project = { ...plan, id: 'project-owned', template: template.id, status: 'Running', services: ['web'] };
  const stopped = { ...project, id: 'project-stopped', name: 'Offline app', status: 'Stopped' };
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    updatedAt: new Date().toISOString(), applications: [project, stopped].map(applicationForProject),
  } }));
  await page.route('**/api/discover/projects/usage', route => route.fulfill({
    json: { [project.id]: { cpuPercent: 2.1, memoryBytes: 16777216 } },
  }));
  await page.goto('/apps');
  const totals = page.getByRole('group', { name: /Total resource use/ });
  await expect(totals).toContainText('2.1%');
  await page.getByRole('searchbox').fill('Offline');
  await expect(totals).toContainText('16 MB');
  await page.getByRole('link', { name: 'Manage Offline app' }).click();
  const dialog = page.getByRole('dialog');
  const color = (text: string) => dialog.getByRole('button', { name: text, exact: true })
    .evaluate(node => getComputedStyle(node).backgroundColor);
  const start = await color('Start');
  await page.keyboard.press('Escape');
  await page.getByRole('searchbox').fill('Test');
  await page.getByRole('link', { name: 'Manage Test app' }).click();
  await expect(dialog.getByRole('button', { name: 'Stop', exact: true })).toBeVisible();
  expect(await color('Stop')).not.toBe(start);
  const bounds = await dialog.boundingBox();
  const disclosure = dialog.locator('details').filter({ hasText: 'Technical details' });
  await disclosure.locator('summary').click();
  await expect.poll(() => disclosure.evaluate(element => {
    const panel = element.closest('[role=dialog]')!.getBoundingClientRect();
    const section = element.getBoundingClientRect();
    return Math.abs(section.top + section.height / 2 - panel.top - panel.height / 2);
  })).toBeLessThan(5);
  expect(await dialog.boundingBox()).toEqual(bounds);
  await dialog.getByRole('button', { name: 'Stop', exact: true }).click();
  await expect(dialog.getByRole('button', { name: 'Stop app' })).toBeVisible();
  expect(await dialog.boundingBox()).toEqual(bounds);
});

test('install hands off to the running job and keeps Discover usable with a queue', async ({ page }) => {
  await installMockApi(page, 'idle');
  const job = { jobId: 'one', subjectId: 'project-one', status: 'running', type: 'install_app',
    steps: [{ id: 'compose:test', status: 'running', label: 'Install Test app' }], createdAt: new Date().toISOString(), updatedAt: new Date().toISOString() };
  const queued = { ...job, jobId: 'two', status: 'queued', subjectId: 'project-two', steps: [{ id: 'compose', label: 'Install Mail' }] };
  let pending = false;
  await page.route('**/api/jobs', route => route.fulfill({ json: pending ? [queued, job] : [] }));
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/discover/projects/preview', route => route.fulfill({ json: review }));
  await page.route('**/api/discover/projects/install', route => {
    pending = true;
    return route.fulfill({ json: job });
  });
  await page.goto('/discover?app=test');
  await expect(page.getByRole('checkbox')).toHaveCount(0);
  await page.getByRole('button', { name: 'Install', exact: true }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByRole('progressbar', { name: 'Installation of Test app' })).toBeInViewport();
  await expect(page.getByText('+1 queued')).toBeVisible();
  await page.getByRole('searchbox').fill('other');
  await expect(page.getByText(/No matching apps/)).toBeVisible();
  await expect(page.getByRole('progressbar', { name: 'Installation of Test app' })).toBeInViewport();
  await page.getByRole('button', { name: /Add your own/ }).click();
  await page.getByRole('menuitem', { name: 'Use an image' }).click();
  await expect(page.getByLabel('Image reference')).toBeVisible();
});

test('a lost progress update resumes without reporting a failed Compose install', async ({ page }) => {
  await installMockApi(page, 'idle');
  const job = { jobId: 'progress', subjectId: 'project-one', status: 'running', type: 'install_app',
    steps: [{ id: 'compose:test', status: 'running', label: 'Install Test app' }],
    createdAt: new Date().toISOString(), updatedAt: new Date().toISOString() };
  let offline = false;
  await page.route('**/api/jobs', route => route.fulfill(offline
    ? { status: 503, json: { message: 'Progress offline' } } : { json: [job] }));
  await page.goto('/discover');
  const popup = page.locator('[data-sonner-toast]');
  await expect(popup).toContainText('Installing Test app');
  offline = true;
  await expect(popup).toContainText('Progress unavailable');
  await expect(popup).not.toContainText('failed');
  offline = false;
  await expect(popup).toContainText('Installing Test app');
  await expect(popup.getByRole('progressbar')).toBeVisible();
});

test('an immediate Compose install failure shows the reason once', async ({ page }) => {
  await installMockApi(page, 'idle');
  const failed = { jobId: 'failed-install', type: 'install_app', subjectId: 'project-test', status: 'failed',
    steps: [{ id: 'compose:test', status: 'failed', label: 'Install Test app' }],
    createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
    error: { code: 'fixture', message: 'The selected port is already in use.', details: {} } };
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/discover/projects/preview', route => route.fulfill({ json: review }));
  let accepted = false;
  await page.route('**/api/jobs', route => route.fulfill({ json: accepted ? [failed] : [] }));
  await page.route('**/api/discover/projects/install', route => {
    accepted = true;
    return route.fulfill({ json: { ...failed, status: 'queued', error: null,
      steps: [{ ...failed.steps[0], status: 'pending' }] } });
  });
  await page.goto('/discover?app=test');
  await page.getByRole('button', { name: 'Install', exact: true }).click();
  await expect(page.locator('[data-sonner-toast]')).toContainText(failed.error.message);
  await expect(page.getByText(failed.error.message, { exact: true })).toHaveCount(1);
});

test('Tailscale review keeps the app off the LAN and My Apps opens only its verified HTTPS link', async ({ page }) => {
  await installMockApi(page, 'idle');
  const privateUrl = 'https://server.example.ts.net:18080';
  await page.route('**/api/network/tailscale/status', route => route.fulfill({
    json: { connected: true, magicDnsReady: true, httpsReady: true, serveReady: false },
  }));
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/discover/projects/preview', route => {
    const data = route.request().postDataJSON();
    if (data.privateAccess) expect(data.lan).toBe(false);
    return route.fulfill({ json: data.privateAccess ? { ...review, id: 'private', plan: { ...plan, privateUrl } } : review });
  });
  await page.goto('/discover');
  await page.getByRole('button', { name: 'Set up Test app' }).click();
  const dialog = page.getByRole('dialog');
  const bounds = await dialog.boundingBox();
  const privateAccess = dialog.getByRole('radio', { name: /Tailscale/ });
  await privateAccess.click();
  await expect(privateAccess).toBeChecked();
  await expect(dialog).toContainText(privateUrl);
  await expect(dialog.getByRole('radio', { name: /Home network/ })).not.toBeChecked();
  expect(await dialog.boundingBox()).toEqual(bounds);
  const project = { ...plan, id: 'project-web', status: 'Running', services: ['web'], privateAccess: true, privateUrl };
  const projects = [project,
    { ...project, id: 'project-offline', name: 'Offline', privateUrl: null, accessIssue: 'Check Tailscale in Access.' },
    { ...project, id: 'project-lan', name: 'Local', privateAccess: false, privateUrl: null, address: '192.168.0.9' },
    { ...project, id: 'project-broker', name: 'Broker', port: 0, privateAccess: false, privateUrl: null, internalPorts: ['broker:1883/tcp'] },
  ];
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    updatedAt: new Date().toISOString(), applications: projects.map(applicationForProject),
  } }));
  await page.goto('/apps');
  await expect(page.getByRole('article').filter({ hasText: template.name }).getByRole('link', { name: 'Open', exact: true })).toHaveAttribute('href', privateUrl);
  await expect(page.getByRole('article').filter({ hasText: 'Local' }).getByRole('link', { name: 'Open', exact: true })).toHaveAttribute('href', 'http://192.168.0.9:18080');
  for (const [name, info] of [['Offline', 'Check Tailscale in Access.'], ['Broker', 'broker:1883/tcp']]) {
    await page.getByRole('link', { name: 'Manage ' + name }).click();
    await expect(dialog).toContainText(info);
    await expect(dialog.getByRole('link', { name: 'Open app' })).toHaveCount(0);
    await page.keyboard.press('Escape');
  }
});

test('My Apps loads one service log on demand and keeps manual projects in Compose', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.setViewportSize({ width: 390, height: 760 });
  const project = { ...plan, id: 'project-test', status: 'Check services', ownerManaged: true,
    services: ['db · exited', 'web · running'], logServices: ['db', 'web'] };
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    updatedAt: new Date().toISOString(), applications: [applicationForProject(project)],
  } }));
  const calls: string[] = [];
  await page.route('**/project-test/logs?*', route => {
    const service = new URL(route.request().url()).searchParams.get('service')!;
    calls.push(service);
    if (calls.length === 3) return route.fulfill({ status: 400, json: { message: 'The container changed.' } });
    return route.fulfill({ json: calls.length === 4 ? [] : [service + ' status', '<b>plain text</b>'] });
  });
  await page.route('**/project-test/settings', route => route.fulfill({ json: {
    revision: 'v2', name: plan.name, yaml, fields: [], port: plan.port, ownerManaged: true,
  } }));
  await page.goto('/apps?focus=managed:project-test');
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByText(/You manage the Compose file/)).toBeVisible();
  await expect(dialog.getByRole('button', { name: 'Edit settings' })).toHaveCount(0);
  const bounds = await dialog.boundingBox();
  expect(calls).toEqual([]);
  const logs = dialog.locator('summary').filter({ hasText: 'Service logs' });
  await logs.click();
  await expect(dialog.getByText(/db status/)).toContainText('<b>plain text</b>');
  await dialog.getByRole('combobox', { name: 'Service' }).selectOption('web');
  await expect(dialog.getByText(/web status/)).toBeVisible();
  await expect(dialog.getByText(/db status/)).toHaveCount(0);
  await dialog.getByRole('button', { name: 'Refresh logs' }).click();
  await expect(dialog.getByRole('alert')).toContainText('The container changed.');
  await expect(dialog.getByText(/web status/)).toHaveCount(0);
  await dialog.getByRole('button', { name: 'Try again' }).click();
  await expect(dialog.getByText(/hasn’t written/)).toBeVisible();
  await logs.click();
  await expect(dialog.getByText(/hasn’t written/)).toHaveCount(0);
  expect(calls).toEqual(['db', 'web', 'web', 'web']);
  expect(await dialog.boundingBox()).toEqual(bounds);
  await dialog.getByRole('button', { name: 'Edit Compose' }).click();
  await expect(page.getByLabel('Compose YAML')).toHaveValue(yaml);
});

test('image review keeps advanced settings and asks about a platform mismatch before install', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.setViewportSize({ width: 390, height: 760 });
  const image = 'example.org/web:1';
  let finish!: () => void;
  const inspection = new Promise<void>(resolve => { finish = resolve; });
  let checks = 0;
  const drafts: unknown[] = [];
  await page.route('**/api/discover/projects/preview', route => {
    drafts.push(route.request().postDataJSON());
    return route.fulfill({ json: { ...review, plan: { ...plan, name: 'Web', images: [image], port: 19080 } } });
  });
  await page.route('**/api/discover/projects/local/platform', async route => {
    checks++;
    await inspection;
    await route.fulfill({ json: { host: 'linux/amd64', status: 'mismatch' } });
  });
  await page.goto('/discover');
  await page.getByRole('button', { name: /Add your own/ }).click();
  await page.getByRole('menuitem', { name: 'Use an image' }).click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('App name').fill('Web');
  await dialog.getByLabel('Image reference').fill(image);
  await dialog.getByLabel('Container HTTP port').fill('80');
  await dialog.getByLabel('Folders to keep').fill('/data\n/config');
  await dialog.getByLabel('Environment settings').fill('TZ=UTC');
  await dialog.getByText('Advanced settings').click();
  await dialog.getByLabel('Server port').fill('19080');
  await dialog.getByRole('combobox', { name: 'Restart behavior' }).selectOption('on-failure');
  await dialog.getByLabel(/CPU limit/).fill('0.5');
  await dialog.getByLabel(/Memory limit/).fill('256');
  expect(checks).toBe(0);
  const bounds = await dialog.boundingBox();
  await dialog.getByRole('button', { name: 'Review' }).click();
  const install = dialog.getByRole('button', { name: 'Install', exact: true });
  await expect(install).toBeDisabled();
  await expect(dialog.getByRole('checkbox')).toHaveCount(0);
  await expect(dialog.getByText('Checking image compatibility…', { exact: true }).first()).toBeVisible();
  finish();
  await expect(dialog.getByText(/doesn’t list a build for linux/)).toBeVisible();
  await expect(install).toBeDisabled();
  await dialog.getByRole('checkbox', { name: /may not run/ }).click();
  await expect(install).toBeEnabled();
  expect(drafts).toEqual([{ name: 'Web', image, webPort: 80, folder: '/data\n/config', environment: 'TZ=UTC',
    options: { hostPort: 19080, restart: 'on-failure', cpus: '0.5', memoryMiB: 256 } }]);
  expect(await dialog.boundingBox()).toEqual(bounds);
  await dialog.getByRole('button', { name: 'Back' }).click();
  await expect(dialog.getByLabel('Folders to keep')).toHaveValue('/data\n/config');
  await dialog.getByLabel('Container HTTP port').clear();
  await dialog.getByText('Advanced settings').click();
  await expect(dialog.getByLabel('Server port')).toHaveCount(0);
  await dialog.getByRole('button', { name: 'Review' }).click();
  await expect(dialog.getByText(/doesn’t list a build for linux/)).toBeVisible();
  await expect(install).toBeDisabled();
  expect(drafts[1]).not.toHaveProperty('webPort');
  expect(drafts[1]).not.toHaveProperty('options.hostPort');
  expect(checks).toBe(1);
});

test('a headless image can be queued with unknown platform metadata without creating a web endpoint', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  const image = 'example.org/worker:1';
  await page.route('**/api/discover/projects/preview', route => route.fulfill({
    json: { ...review, plan: { ...plan, images: [image], port: 0, address: '', name: 'Worker', ownerManaged: false } },
  }));
  await page.route('**/api/discover/projects/local/platform', route => route.fulfill({ json: { status: 'unknown', host: 'linux/amd64' } }));
  await page.route('**/api/discover/projects/install', route => route.fulfill({ json: {
    jobId: 'worker', subjectId: 'local', status: 'queued', type: 'install_app', steps: [],
  } }));
  await page.goto('/discover?source=image');
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('App name').fill('Worker');
  await dialog.getByLabel('Image reference').fill(image);
  await dialog.getByRole('button', { name: 'Review' }).click();
  await expect(dialog.getByText(/Platform support is unknown/)).toBeVisible();
  await expect(dialog.getByText(/no web page/)).toBeVisible();
  await expect(dialog.getByRole('radio')).toHaveCount(0);
  await expect(dialog.getByRole('checkbox')).toHaveCount(0);
  const request = page.waitForRequest('**/api/discover/projects/install');
  await dialog.getByRole('button', { name: 'Install', exact: true }).click();
  expect((await request).postDataJSON()).toEqual({ reviewId: 'local', approved: true, manageYaml: false });
  await expect(dialog).toHaveCount(0);
});

test('one project popup follows the job through queue, progress and completion without a duplicate history record', async ({ page }) => {
  await installMockApi(page, 'idle');
  const job = {
    jobId: 'one', subjectId: 'project-example', status: 'queued', type: 'install_app',
    steps: [{ id: 'compose:test', status: 'pending', label: 'Install Test app' }],
    createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
  };
  let receipts = 0;
  await page.route('**/api/activity**', route => {
    if (route.request().method() === 'POST') receipts++;
    return route.fulfill({ json: [] });
  });
  await page.route('**/api/jobs', route => route.fulfill({ json: [job] }));
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.goto('/discover');
  const popup = page.locator('[data-sonner-toast]');
  await expect(popup).toContainText('Test app queued');
  await expect(popup.getByRole('progressbar')).toHaveCount(0);
  job.status = 'running';
  await expect(popup).toContainText('Installing Test app');
  await expect(popup.getByRole('progressbar')).toBeVisible();
  job.status = 'succeeded';
  await expect(popup).toContainText('Test app installed');
  await expect(popup.getByRole('progressbar')).toHaveCount(0);
  await expect(popup.locator('[data-tone="success"]')).toHaveCount(1);
  await popup.getByRole('button', { name: 'Details' }).click();
  await expect(page.locator('summary').filter({ hasText: 'Test app installed' })).toHaveCount(1);
  expect(receipts).toBe(0);
});

for (const width of [320, 1440]) {
  test('My Apps keeps one fixed-height card through an install at ' + width + 'px', async ({ page }, testInfo) => {
    await installMockApi(page, 'idle');
    await page.setViewportSize({ width, height: 900 });
    const project = { ...plan, id: 'project-test', template: template.id, status: 'Running', services: ['web'] };
    const job = {
      jobId: 'install', subjectId: project.id, status: 'queued', type: 'install_app',
      steps: [{ id: 'compose:test', status: 'pending', label: 'Install Test app' }],
      createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
    };
    let registered = false;
    await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
    await page.route('**/api/jobs', route => route.fulfill({ json: [job] }));
    await page.route('**/api/application-state**', route => route.fulfill({ json: {
      updatedAt: new Date().toISOString(), applications: registered ? [applicationForProject(project)] : [],
    } }));
    await page.goto('/apps');
    const card = page.getByRole('article').filter({ hasText: template.name });
    const status = card.getByRole('status');
    const height = () => card.evaluate(el => el.getBoundingClientRect().height);
    await expect(status).toHaveText('Queued');
    await expect(card.getByRole('progressbar')).toHaveCount(0);
    await card.getByRole('button', { name: 'View activity' }).click();
    await expect(page.getByRole('dialog', { name: 'Activity' })).toContainText('Test app queued');
    await page.keyboard.press('Escape');
    const queuedHeight = await height();

    job.status = 'running';
    await expect(status).toHaveText('Installing');
    await expect(status.getByRole('progressbar')).toBeVisible();
    expect(await height()).toEqual(queuedHeight);
    registered = true;
    await page.getByRole('button', { name: 'Refresh status' }).click();
    await expect(card.getByRole('link', { name: 'Manage Test app' })).toBeVisible();
    await expect(card).toHaveCount(1);
    await expect(status).toHaveText('Installing');
    await expect(card).not.toContainText('Running');
    await expect(card.locator('.feedback-card')).toHaveCount(0);
    await expect(card.getByRole('link', { name: 'Open' })).toHaveCount(0);
    expect(await height()).toEqual(queuedHeight);
    expect(await status.getByText('Installing').evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
    expect(await status.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
    await card.screenshot({ path: testInfo.outputPath('installing-card.png') });

    job.status = 'succeeded';
    await expect(status).toHaveText('Running');
    await expect(card.getByRole('progressbar')).toHaveCount(0);
    expect(await height()).toEqual(queuedHeight);
    expect(await card.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
  });
}

test('a failed installation can be deleted only after confirming data loss', async ({ page }) => {
  await installMockApi(page, 'idle');
  const project = { ...plan, id: 'project-failed', template: template.id, status: 'Not started', services: [] };
  let removed = false;
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    updatedAt: new Date().toISOString(), applications: removed ? [] : [applicationForProject(project)],
  } }));
  await page.route('**/project-failed/delete', route => {
    expect(route.request().postDataJSON()).toEqual({ confirmed: true, name: project.name });
    removed = true;
    return route.fulfill({ json: { jobId: 'delete', subjectId: project.id, status: 'succeeded', type: 'uninstall_app', steps: [] } });
  });
  await page.goto('/apps?focus=managed:project-failed');
  const dialog = page.getByRole('dialog');
  const erase = dialog.getByRole('button', { name: 'Delete app permanently' });
  await expect(dialog.getByRole('button', { name: 'Remove containers' })).toHaveCount(0);
  await erase.click();
  await expect(dialog).toContainText('Existing backups stay available');
  await dialog.getByRole('button', { name: 'Cancel' }).click();
  expect(removed).toBe(false);
  await erase.click();
  await erase.click();
  await expect(dialog).toHaveCount(0);
  await expect(page.getByText('No apps installed yet')).toBeVisible();
  await page.goto('/discover');
  await expect(page.getByRole('button', { name: 'Set up Test app' })).toBeEnabled();
});

test('stopped private app can back up while its link awaits cleanup', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  const project = { ...plan, id: 'project-private', status: 'Stopped', services: ['web'], privateAccess: true,
    accessIssue: 'Reconnect Tailscale and retry link removal. The app port stays reserved.' };
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    updatedAt: new Date().toISOString(), applications: [applicationForProject(project)],
  } }));
  await page.goto('/apps?focus=managed:project-private');
  const dialog = page.getByRole('dialog');
  await expect(dialog).toContainText('port stays reserved');
  await expect(dialog.getByRole('button', { name: 'Retry link removal' })).toBeEnabled();
  await dialog.getByText('Backups', { exact: true }).click();
  await expect(dialog.getByRole('button', { name: 'Back up now' })).toBeEnabled();
});

test('Discover and editing preserve both LAN and Tailscale when the owner requests both', async ({ page }) => {
  await installMockApi(page, 'empty');
  const privateUrl = 'https://server.example.ts.net:18080';
  const lanAddress = '192.168.1.5';
  const both = { ...plan, address: lanAddress, privateUrl };
  await page.route('**/api/network/tailscale/status', route => route.fulfill({
    json: { connected: true, magicDnsReady: true, httpsReady: true },
  }));
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/discover/projects/preview', route => {
    const request = route.request().postDataJSON();
    if (!request.privateAccess) return route.fulfill({ json: review });
    expect(request.lan).toBe(true);
    return route.fulfill({ json: { ...review, id: 'dual', plan: both } });
  });
  await page.goto('/discover');
  await page.getByRole('button', { name: 'Set up Test app' }).click();
  const dialog = page.getByRole('dialog');
  const option = dialog.getByRole('radio', { name: 'Both' });
  await option.click();
  await expect(option).toBeChecked();
  await expect(dialog).toContainText(privateUrl);
  await expect(dialog).toContainText(lanAddress);
  await expect(dialog).toContainText('Everyone on your home network');

  const project = { ...both, id: 'project-test', audience: 'both', privateAccess: true,
    template: template.id, status: 'Running', services: ['web'] };
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    updatedAt: new Date().toISOString(), applications: [applicationForProject(project)],
  } }));
  await page.route('**/project-test/settings', route => route.fulfill({ json: {
    revision: 'v1', name: plan.name, yaml, fields: [], port: plan.port, lan: true, privateAccess: true,
  } }));
  await page.route('**/project-test/preview', route => {
    expect(route.request().postDataJSON()).toMatchObject({ revision: 'v1', lan: true, privateAccess: true });
    return route.fulfill({ json: { ...review, id: 'edit', plan: both } });
  });
  await page.goto('/apps?focus=managed:project-test');
  await dialog.getByRole('button', { name: 'Edit Compose' }).click();
  await dialog.getByRole('button', { name: 'Review', exact: true }).click();
  await expect(option).toBeChecked();
  await expect(dialog).toContainText(privateUrl);
  await expect(dialog).toContainText(lanAddress);
});

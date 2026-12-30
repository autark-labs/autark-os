import { expect, test } from 'playwright/test';
import { installMockApi, stabilizePage } from './support/mockApi';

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
    const lan = dialog.getByRole('radio', { name: /home network/ });
    await expect(lan).toBeVisible();
    const bounds = await dialog.boundingBox();
    const checkbox = await lan.boundingBox();
    await dialog.getByRole('checkbox', { name: /trust/ }).click();
    await expect(install).toBeEnabled();
    expect(await dialog.boundingBox()).toEqual(bounds);
    await lan.focus();
    await page.keyboard.press('Space');
    await expect(install).toBeDisabled();
    expect(await dialog.boundingBox()).toEqual(bounds);
    expect(await lan.boundingBox()).toEqual(checkbox);
    approve();
    await expect(dialog).toContainText('192.168.1.10');
    await expect(install).toBeEnabled();
    expect(await dialog.boundingBox()).toEqual(bounds);
    expect(await lan.boundingBox()).toEqual(checkbox);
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
    updatedAt: new Date().toISOString(), applications: [], projects: [project],
  } }));
  await page.route('**/project-test/settings', route => route.fulfill({ json: { revision: 'v1', name: plan.name, yaml, fields: [], port: plan.port, lan: false } }));
  const next = yaml.replace('example/test', 'example/test:2');
  await page.route('**/project-test/preview', route => {
    expect(route.request().postDataJSON()).toEqual({ name: plan.name, revision: 'v1', lan: false, yaml: next });
    return route.fulfill({ json: { ...review, id: 'revision-review', changes: ['web · image changed'], plan: { ...plan, yaml: next } } });
  });
  await page.route('**/project-test/redeploy', route => route.fulfill({ status: 400, json: { message: 'Settings changed. Reopen this app.' } }));
  await page.goto('/apps?focus=managed:project-test');
  await page.getByRole('button', { name: 'Edit Compose' }).click();
  await expect(page.getByLabel('Compose YAML')).toHaveValue(yaml);
  await page.getByLabel('Compose YAML').fill(next);
  await page.getByRole('button', { name: 'Review', exact: true }).click();
  await expect(page.getByText('web · image changed')).toBeVisible();
  await page.getByRole('checkbox', { name: /trust/ }).click();
  const request = page.waitForRequest('**/project-test/redeploy');
  await page.getByRole('button', { name: 'Redeploy' }).click();
  expect((await request).postDataJSON()).toEqual({ reviewId: 'revision-review', approved: true });
  await expect(page.getByText(/Settings changed/)).toBeVisible();
});

test('management stays fixed and centers the expanded controls inside the panel', async ({ page }) => {
  await installMockApi(page, 'idle');
  await page.setViewportSize({ width: 390, height: 760 });
  const project = { ...plan, id: 'project-owned', template: template.id, status: 'Running', services: ['web'] };
  const stopped = { ...project, id: 'project-stopped', name: 'Offline app', status: 'Stopped' };
  await page.route('**/api/discover/projects', route => route.fulfill({ json: [template] }));
  await page.route('**/api/application-state*', route => route.fulfill({ json: {
    updatedAt: new Date().toISOString(), applications: [], projects: [project, stopped],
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
  await page.getByRole('checkbox', { name: /trust/ }).click();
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

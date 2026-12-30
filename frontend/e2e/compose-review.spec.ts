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
    const lan = dialog.getByRole('checkbox', { name: /local network/ });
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

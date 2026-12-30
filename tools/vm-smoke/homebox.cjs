// One real owner journey against a disposable VM. No test server or mocked routes.
const { chromium } = require('../../frontend/node_modules/playwright');
const { execFileSync } = require('node:child_process');
const { randomBytes } = require('node:crypto');
const fs = require('node:fs');
const { setTimeout: wait } = require('node:timers/promises');

const [, , phase, dashboardPort, appPort, version, buildSha, source] = process.argv;
const custom = source === 'custom';
let appId = 'homebox';
const dashboard = 'http://127.0.0.1:' + dashboardPort;
const home = 'http://127.0.0.1:' + appPort;
const button = (page, name) => page.getByRole('button', { name, exact: true });
const random = () => randomBytes(20).toString('hex');
const read = file => JSON.parse(fs.readFileSync(file, 'utf8'));
const save = (file, value) => fs.writeFileSync(file, JSON.stringify(value), { mode: 0o600 });
const result = phase === 'cold-boot' ? read('results.json') : { jobs: [] };
const state = phase === 'cold-boot' ? read('private.json') : {
  admin: random() + 'Ab1!', password: random() + 'Ab1!', email: random() + '@example.invalid',
  title: 'Cordless drill ' + random().slice(0, 8),
};
const pepper = 'HBOX_AUTH_API_KEY_PEPPER';
let browser, page;

function progress(message) {
  result.stage = message;
  save('results.json', result);
  console.log(new Date().toISOString(), message);
}

function check(value, message) {
  if (!value) throw new Error(message);
}

function ssh(...args) {
  return execFileSync('ssh', ['-F', 'ssh_config', ...args], {
    encoding: 'utf8', timeout: 15000, stdio: ['ignore', 'pipe', 'pipe'],
  }).trim();
}

async function api(path, data) {
  const response = await page.request.fetch(dashboard + '/api/' + path, {
    method: data === undefined ? 'GET' : 'POST', data, timeout: 30000,
  });
  check(response.ok(), 'Core ' + path + ' returned ' + response.status());
  return response.json();
}

async function until(description, probe, seconds = 90) {
  const end = Date.now() + seconds * 1000;
  while (Date.now() < end) {
    if (await probe()) return;
    await wait(1000);
  }
  throw new Error('Timed out waiting for ' + description);
}

async function connect() {
  progress('Checking Core, owner login and catalog configuration');
  page = await browser.newPage({ viewport: { width: 1440, height: 1050 } });
  await until('Core readiness', () => api('health').then(v => v.status === 'ok', () => false));
  const boot = ssh('guest', 'cat /proc/sys/kernel/random/boot_id');
  if (phase === 'install') {
    state.boot = boot;
    check(!(await api('admin/security/status')).claimed, 'Expected a fresh appliance');
    const setupCode = ssh('guest', 'sudo -n autark-os admin setup-code');
    check((await api('admin/security/claim', { setupCode, password: state.admin })).authorized, 'Claim failed');
  } else {
    check(boot !== state.boot, 'Guest boot ID did not change');
    check((await api('admin/security/login', { password: state.admin })).authorized, 'Login failed');
  }
  const system = await api('system/version');
  check(system.version === version && system.buildSha === buildSha, 'Unexpected build identity');
  if (phase === 'install') {
    progress('Finishing setup with no starter apps and backups deferred');
    await page.goto(dashboard + '/discover');
    await page.getByText('Configure backups later', { exact: true }).click();
    await button(page, 'Review setup').click();
    await button(page, 'Finish setup').click();
    await button(page, 'Finish setup').waitFor({ state: 'hidden' });
    check((await api('apps')).length === 0, 'Found existing apps');
    const initial = await api('discover/apps/catalog/status');
    check(initial.configurable && initial.state === 'disabled', 'Expected owner opt-in');
    if (custom) await createCustom();
    else await enableCommunity();
    check((await api('apps')).length === 0, 'Opt-in installed an app');
  }
  if (custom) {
    const entries = (await api('discover/apps/catalog/custom')).entries;
    check(entries.length === 1 && entries[0].approved, 'Private approval missing');
    appId = entries[0].definition.id;
    check(/^custom-app-[a-f0-9]{32}$/.test(appId), 'Unexpected private ID');
    check((await api('discover/apps/catalog/status')).state === 'disabled', 'Community unexpectedly enabled');
  } else {
    await until('signed Community catalog', async () => {
      const catalog = await api('discover/apps/catalog/status');
      if (catalog.state !== 'current') return false;
      result.catalogRevision = catalog.revision;
      return true;
    });
  }
  const apps = await api('discover/apps');
  const hb = apps.find(item => item.app.id === appId);
  check(hb?.policy.source === (custom ? 'custom' : 'community') && hb.app.runtime.generatedSecrets.includes(pepper),
    'Homebox recipe missing or incompatible');
  result.homebox = hb.app.version;
  result.communityCount = apps.filter(item => item.policy.source === 'community').length;
  result.total = apps.length;
  result.source = hb.policy.source;
  if (!custom) check(hb.app.category === 'Home & health', 'Unexpected Homebox category');
}

async function enableCommunity() {
  progress('Enabling Community through Discover');
  await page.goto(dashboard + '/discover');
  await button(page, 'Community apps').click();
  await button(page, 'Enable Community').click();
  await button(page, 'Select Homebox').waitFor({ timeout: 60000 });
  const choose = async (name, option) => {
    await page.getByRole('combobox', { name, exact: true }).click();
    await page.getByRole('option', { name: option, exact: true }).click();
  };
  await choose('Category', 'Home & health');
  await choose('Publisher', 'sysadminsmedia');
  await choose('Source', 'Community');
  await button(page, 'Select Homebox').waitFor();
}

async function createCustom() {
  progress('Creating a private Homebox recipe through Discover');
  await page.goto(dashboard + '/discover');
  await button(page, 'Custom apps').click();
  const dialog = page.getByRole('dialog');
  const fill = (label, text) => dialog.getByLabel(label).fill(text);
  await fill('App name', 'Private inventory');
  await fill('Public image', 'sysadminsmedia/homebox');
  await fill('Version tag', '0.27.1');
  await fill('HTTP port', '7745');
  await dialog.locator('summary').click();
  await button(dialog, 'Add folder').click();
  await fill('Folder name', 'inventory');
  await fill('Container path', '/data');
  await fill('Generated secret names', pepper);
  await fill('Health check path', '/api/v1/status');
  await button(dialog, 'Review recipe').click();
  const save = button(dialog, 'Approve and save');
  await save.waitFor();
  check(await save.isDisabled() && (await dialog.innerText()).includes('sha256:'), 'Missing digest or consent');
  await dialog.getByRole('checkbox').press('Space');
  await save.click();
  await button(page, 'Select Private inventory').waitFor();
}

async function revokeAndRestore() {
  progress('Exporting, revoking and re-approving the exact private recipe');
  await page.goto(dashboard + '/discover');
  const dialog = page.getByRole('dialog');
  await button(page, 'Custom apps').click();
  await dialog.getByRole('button', { name: /Private inventory.*Approved/ }).click();
  const [file] = await Promise.all([page.waitForEvent('download'), button(dialog, 'Export recipe').click()]);
  const exported = read(await file.path());
  check(exported.id === 'homebox' && exported.generatedSecrets.includes(pepper) && !exported.secrets.length
    && !JSON.stringify(exported).includes(appId), 'Unexpected contribution export');
  await button(dialog, 'Revoke approval').click();
  await button(dialog, 'Confirm revocation').click();
  await dialog.waitFor({ state: 'hidden' });
  check(!(await api('discover/apps')).some(a => a.app.id === appId), 'Revoked listing remained visible');
  check((await api('apps/' + appId)).state === 'ready', 'Revocation changed the running app');
  await button(page, 'Custom apps').click();
  await dialog.getByRole('button', { name: /Private inventory.*Revoked/ }).click();
  await dialog.getByRole('checkbox').click();
  await button(dialog, 'Restore approval').click();
  await button(page, 'Select Private inventory').waitFor();
  result.revocation = true;
}

async function job(current) {
  const start = Date.now();
  await until(current.type, async () => {
    current = await api('jobs/' + current.jobId);
    return !['pending', 'running', 'queued'].includes(current.status);
  }, 240);
  const seconds = (Date.now() - start) / 1000;
  result.jobs.push({ type: current.type, status: current.status, seconds });
  progress(current.type + ' ' + current.status + ' in ' + seconds + ' s');
  check(current.status === 'succeeded', 'Core job failed');
}

async function install() {
  progress('Approving Homebox in Discover');
  await page.goto(dashboard + '/discover?detail=' + appId);
  const settings = page.getByRole('region', { name: 'Installation settings', exact: true });
  const accept = settings.getByRole('checkbox', { name: /accept the risks and permissions/ });
  await accept.waitFor();
  const submit = button(settings, 'Install');
  check(await submit.isDisabled() && (await settings.innerText()).includes(pepper),
    'Missing risk acknowledgement or secret disclosure');
  await accept.click();
  const [response] = await Promise.all([
    page.waitForResponse(r => r.url().endsWith('/' + appId + '/install')), submit.click(),
  ]);
  check(response.ok(), 'Install request rejected');
  await job(await response.json());
}

// Follow the actual loopback mapping. A reinstall may choose another free port.
async function withHomebox(action) {
  const container = ssh('guest', 'sudo -n docker ps -q --filter name=_' + appId);
  check(/^[a-f0-9]{12}$/.test(container), 'Expected one Homebox container');
  const binding = ssh('guest', 'sudo -n docker port ' + container + ' 7745/tcp');
  check(/^127\.0\.0\.1:\d+$/.test(binding), 'Homebox must be loopback-only');
  const forward = '127.0.0.1:' + appPort + ':' + binding;
  ssh('-O', 'forward', '-L', forward, 'guest');
  try {
    await until('Homebox', () => fetch(home, { signal: AbortSignal.timeout(4000) })
      .then(r => r.ok, () => false));
    await action(container);
  } finally {
    ssh('-O', 'cancel', '-L', forward, 'guest');
  }
}

async function login() {
  const h = await browser.newPage();
  let authorization;
  h.on('request', r => {
    if (r.url().startsWith(home + '/api/v1/') && r.headers().authorization)
      authorization = r.headers().authorization;
  });
  await h.goto(home);
  await h.locator('#login-username').fill(state.email);
  await h.locator('#login-password').fill(state.password);
  await button(h, 'Login').click();
  await h.getByText("Smoke Pilot's Home", { exact: true }).first().waitFor();
  return { h, headers: authorization ? { Authorization: authorization } : {} };
}

async function populate(container) {
  progress('Registering, saving an inventory item and issuing a temporary key');
  state.container = container;
  const registration = await browser.newPage();
  await registration.goto(home);
  await registration.getByText('Register', { exact: true }).click();
  await registration.locator('#register-email').fill(state.email);
  await registration.locator('#register-name').fill('Smoke Pilot');
  await registration.locator('#register-password').fill(state.password);
  await button(registration, 'Register').click();
  await registration.locator('#login-username').waitFor();
  await registration.close();

  const { h, headers } = await login();
  await h.getByText('Garage', { exact: true }).first().click();
  await h.waitForURL(u => u.pathname.includes('-'));
  await h.getByText('Create', { exact: true }).first().click();
  await h.getByRole('menuitem', { name: /Item/ }).click();
  const dialog = h.getByRole('dialog');
  await dialog.getByText('Garage', { exact: true }).waitFor();
  await dialog.getByRole('textbox', { name: /Item Name/ }).fill(state.title);
  await button(dialog, 'Create').click();
  await h.waitForURL(/\/item\/[0-9a-f-]{36}$/);
  state.id = h.url().split('/').pop();
  const response = await h.request.post(home + '/api/v1/users/self/api-keys', {
    headers, data: { name: 'VM smoke', expiresAt: new Date(Date.now() + 3600000).toISOString() },
  });
  check(response.status() === 201, 'Key creation failed');
  state.key = await response.json();
  check(state.key.token && state.key.id, 'Missing key');
  await h.close();
}

async function verify(container, revoke = false) {
  progress('Checking inventory with a fresh login and the original API key');
  if (state.removed) check(state.container !== container, 'Container was not replaced');
  const { h, headers } = await login();
  await h.goto(home + '/item/' + state.id);
  await h.getByText(state.title, { exact: true }).first().waitFor();
  check((await h.locator('body').innerText()).includes('Garage'), 'Location lost');
  const lookup = () => fetch(home + '/api/v1/entities/' + state.id, {
    headers: { Authorization: 'Bearer ' + state.key.token }, signal: AbortSignal.timeout(10000),
  });
  const entity = await lookup();
  check(entity.ok && (await entity.json()).id === state.id, 'Original API key or item lost');
  if (revoke) {
    const del = await h.request.delete(home + '/api/v1/users/self/api-keys/' + state.key.id, { headers });
    check(del.status() === 204 && [401, 403].includes((await lookup()).status), 'Revocation failed');
    result.keyRevoked = true;
  }
  await h.close();
}

function checkStorage() {
  const evidence = ssh('guest', 'sudo -n sh -ec \'cd /var/lib/autark-os/apps/' + appId + '; ' +
    'test "$(stat -c %u:%a .autark-secrets.env)" = 0:600; test -s inventory/homebox.db; ' +
    'stat -c %i inventory/homebox.db; sha256sum .autark-secrets.env\'');
  if (state.storage) check(evidence === state.storage, 'Secret or database replaced');
  state.storage = evidence;
}

async function run() {
  browser = await chromium.launch();
  if (phase === 'check') return;
  await connect();
  if (phase === 'install') {
    await install();
    checkStorage();
    await withHomebox(async container => { await populate(container); await verify(container); });
    if (custom) await revokeAndRestore();
    await job(await api('apps/' + appId + '/restart', {}));
    checkStorage();
    await withHomebox(verify);
    const plan = await api('apps/' + appId + '/uninstall-plan');
    check(plan.safetyCheckpointPlanned === false, 'Expected data retention without a checkpoint');
    await job(await api('apps/' + appId + '/stop', {}));
    await job(await api('apps/' + appId + '/uninstall', {}));
    check((await api('apps')).length === 0 && !ssh('guest', 'sudo -n docker ps -aq --filter name=_' + appId),
      'Homebox still present');
    state.removed = true;
    checkStorage();
    await install();
    checkStorage();
    await withHomebox(verify);
    save('private.json', state);
  } else {
    checkStorage();
    await until('ready after cold boot', async () => (await api('apps/' + appId)).state === 'ready');
    await withHomebox(container => verify(container, true));
  }
  await api('admin/security/logout', {});
  delete result.stage;
  save('results.json', result);
}

run().catch(error => {
  // Never include request bodies, authorization headers or the browser trace.
  console.error('Failed at', result.stage || 'browser startup', error.message.split('\n')[0].slice(0, 160),
    error.stack.split('\n').filter(line => line.includes('homebox.cjs:')).slice(-2));
  process.exitCode = 1;
}).finally(() => browser?.close());

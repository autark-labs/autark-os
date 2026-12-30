import test from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, readFileSync, rmSync, statSync, symlinkSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { inspect, render } from './plan.js'
import { prepare, readProject } from './project.js'

const example = name => readProject('../../backend/src/main/resources/projects/' + name)
const minimal = () => ({ id: 'example', compose: { services: { app: { image: 'example/app:1' } } } })
function temp(t) {
  const dir = mkdtempSync(join(tmpdir(), 'autark-test-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  return dir
}

test('a web project with no questions gets a single local port', () => {
  const app = example('it-tools')
  assert.deepEqual(app.configuration, [])
  assert.deepEqual(render(app, {}, 18500).services.tools.ports, ['127.0.0.1:18500:80'])
  for (const port of [undefined, 0, 22, 65536, 8080.5]) assert.throws(() => render(app, {}, port))
})

test('headless Compose works without a metadata file or synthetic browser link', () => {
  const app = example('mosquitto')
  assert.equal(app.endpoint, undefined)
  assert.equal(app.web, undefined)
  assert.deepEqual(render(app, {}), app.compose)
})

test('three fields configure Gogs and edits never mutate the source', () => {
  const app = example('gogs')
  const env = answers => render(app, answers, 16000).services.git.environment
  assert.deepEqual(env({ ZONE: 'America/Toronto', USER_ID: '1201' }),
    { TZ: 'America/Toronto', PUID: '1201', PGID: '1000' })
  assert.equal(env({ ZONE: 'Etc/UTC' }).PUID, '1000')
  for (const values of [{}, {ZONE:'unknown'}, {ZONE:'Etc/UTC', P:1}, {ZONE:'Etc/UTC',USER_ID:'0'}]) {
    assert.throws(() => env(values))
  }
})

test('an owner value stays literal and cannot interpolate host variables', () => {
  const app = minimal()
  app.metadata = {configuration:[{key:'LABEL',type:'text',label:'Site name',required:true}]}
  app.compose.services.app.environment = { SITE: '${LABEL}' }
  const project = inspect(app)
  const text = 'Hello: "world" #1'
  assert.equal(render(project, {LABEL:text}).services.app.environment.SITE, text)
  for (const value of [' ', '\nx', '${HOME}', '$PATH', {}]) assert.throws(() => render(project,{LABEL:value}))
})

test('database password is shared with the web container but the database has no published port', () => {
  const {db, tracker} = render(example('redmine'), {}, 18765).services
  assert.equal(db.ports, undefined)
  assert.match(db.environment.POSTGRES_PASSWORD, /^\$\{AUTARK_/)
  assert.equal(db.environment.POSTGRES_PASSWORD, tracker.environment.REDMINE_DB_PASSWORD)
  assert.notEqual(db.environment.POSTGRES_PASSWORD, tracker.environment.REDMINE_SECRET_KEY_BASE)
})

test('preparation maintains private secrets and fails closed if settings disappear', t => {
  const output = join(temp(t), 'test')
  const app = example('homebox')
  const env = join(output,'.env')
  const run = () => prepare(app, output, {}, 18181)
  run()
  const settings = readFileSync(env,'utf8')
  assert.match(settings, /^AUTARK_API_KEY_PEPPER=[a-f0-9]{96}\n$/)
  assert.equal(statSync(env).mode & 0o777, 0o600)
  assert.ok(!readFileSync(join(output,'compose.yaml'),'utf8').includes(settings.split('=')[1].trim()))
  run()
  assert.equal(readFileSync(env,'utf8'),settings)
  assert.throws(() => prepare(example('redmine'),output,{},18181))
  assert.throws(() => render(app, { API_KEY_PEPPER:'bad' }, 18181))
  rmSync(env)
  assert.throws(run)
})

test('an unrelated directory or symlink cannot become pilot output', t => {
  const dir = temp(t)
  const app = example('mosquitto')
  assert.throws(() => prepare(app, dir, {}))
  symlinkSync(dir, join(dir,'link'))
  assert.throws(() => prepare(app, join(dir,'link'), {}))
})

test('reject privileged features, external mounts, unresolved variables and implicit credentials', () => {
  for (const override of [
    {privileged:true}, {network_mode:'host'}, {command:'test'}, {build:'.'}, {devices:[]},
    {volumes:['/var/run/docker.sock:/var/run/docker.sock']}, {volumes:['./data:/data']},
    {ports:['8080:80']}, {ports:['0.0.0.0:${HOST_PORT}:80']}, {env_file:'.env'},
    {environment:null}, {environment:{API_KEY:'example'}}, {environment:{SECRET:'oops'}}, {environment:{TEST:'${UNKNOWN}'}},
    {depends_on:['app']}, {depends_on:['missing']}, {image:'app:${VERSION}'}
  ]) {
    const app = minimal()
    Object.assign(app.compose.services.app, override)
    assert.throws(() => inspect(app))
  }
  const app = minimal()
  app.compose.volumes = {data:{external:true}}
  assert.throws(() => inspect(app))
})

test('reject duplicate fields, unused metadata and unsupported hooks', () => {
  const field = {key:'X',label:'Example',type:'text'}
  for (const metadata of [{script:'run'}, {web:'app'}, {configuration:[field,field]},
    {configuration:[field]}, {configuration:[{...field,type:'secret',default:'bad'}]}]) {
    assert.throws(() => inspect({...minimal(),metadata}))
  }
})

test('reject duplicate YAML keys, anchors and oversized input', t => {
  const dir = temp(t)
  for (const service of ['image: test:1, image: other:2','image: &img test:1','image: ' + 'x'.repeat(33000)]) {
    writeFileSync(join(dir,'compose.yaml'),'services:\n  web: {' + service + '}')
    assert.throws(() => readProject(dir))
  }
})

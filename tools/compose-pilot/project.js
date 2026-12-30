import { randomBytes } from 'node:crypto'
import { closeSync, existsSync, lstatSync, mkdirSync, openSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { basename, join, resolve } from 'node:path'
import { dump, JSON_SCHEMA, load } from 'js-yaml'
import { inspect, render } from './plan.js'

function readYaml(path) {
  const stat = lstatSync(path)
  if (!stat.isFile() || stat.size > 32768) throw new Error('Expected a small regular YAML file')
  return load(readFileSync(path, 'utf8'), {
    schema: JSON_SCHEMA, maxDepth: 12,
    listener(event, state) {
      if (event === 'close' && state.anchor) throw new Error('Expand YAML anchors before review')
    }
  })
}

export function readProject(folder) {
  const metadata = join(folder, 'autark.yaml')
  return inspect({
    id: basename(resolve(folder)),
    compose: readYaml(join(folder, 'compose.yaml')),
    metadata: existsSync(metadata) ? readYaml(metadata) : undefined,
  })
}

function checkPrivate(path, kind) {
  const stat = lstatSync(path)
  if (!stat[kind]() || stat.uid !== process.getuid() || (stat.mode & 0o077)) {
    throw new Error('Use a private, owner-controlled output directory')
  }
}

function writeNew(path, contents) {
  const fd = openSync(path, 'wx', 0o600)
  try { writeFileSync(fd, contents) } finally { closeSync(fd) }
}

// Write only to a new project directory or the matching pilot output.
// The CLI never invokes Docker and never serializes a resolved secret into Compose.
export function prepare(project, folder, answers, port) {
  const yaml = dump(render(project, answers, port), { noRefs: true, lineWidth: -1 })
  const names = project.configuration.filter(f => f.type === 'secret').map(f => 'AUTARK_' + f.key).sort()
  const marker = join(folder, '.autark-pilot')
  const identity = JSON.stringify([project.id, names])
  const env = join(folder, '.env')
  if (!existsSync(folder)) {
    mkdirSync(folder, { mode: 0o700 })
    writeNew(marker, identity)
    writeNew(env, names.map(key => key + '=' + randomBytes(48).toString('hex') + '\n').join(''))
  } else {
    checkPrivate(folder, 'isDirectory')
    checkPrivate(marker, 'isFile')
    if (readFileSync(marker, 'utf8') !== identity) throw new Error('Different project or secret set. Choose a new directory.')
    checkPrivate(env, 'isFile')
    const keys = readFileSync(env, 'utf8').split('\n').filter(Boolean).map(line =>
      /^([A-Z0-9_]+)=[a-f0-9]{96}$/.exec(line)?.[1])
    if (JSON.stringify(keys) !== JSON.stringify(names)) throw new Error('Restore the original private settings')
  }
  const staging = join(folder, '.compose-' + randomBytes(12).toString('hex'))
  writeNew(staging, yaml)
  renameSync(staging, join(folder, 'compose.yaml'))
}

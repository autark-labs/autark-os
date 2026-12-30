import { readFileSync, readdirSync, writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { readProject } from './project.js'

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8')
const samples = readdirSync(new URL('../../backend/src/main/resources/projects/', import.meta.url)).map(id =>
  readProject(fileURLToPath(new URL('../../backend/src/main/resources/projects/' + id, import.meta.url))))
const json = JSON.stringify(samples).replaceAll('<', '\\u003c')
const library = read('node_modules/js-yaml/dist/js-yaml.min.js')
const license = read('node_modules/js-yaml/LICENSE')
const html = read('form.html').replace('<!-- scripts -->', () =>
  '<!-- js-yaml\n' + license + '--><script>' + library + '</script>' +
  '<script type="module">const projects = ' + json + ';\n' + read('plan.js') + '\n' + read('form.js') + '</script>')
writeFileSync('demo.html', html)
console.log('Open demo.html in a browser. All processing stays on this device.')

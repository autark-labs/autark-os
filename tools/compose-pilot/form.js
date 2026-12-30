const find = selector => document.querySelector(selector)
const form = find('form')
let current, download

function element(tag, text) {
  const node = document.createElement(tag)
  node.textContent = text
  return node
}

function addField(container, field) {
  const label = element('label', field.label)
  const control = document.createElement(field.type === 'select' ? 'select' : 'input')
  if (field.type === 'select') {
    control.add(new Option('Choose an option', ''))
    for (const option of field.options) control.add(new Option(option, option))
  } else {
    control.type = field.type
    if (field.type === 'number') {
      control.min = field.key === 'HOST_PORT' ? '1024' : '1'
      control.max = field.key === 'HOST_PORT' ? '65535' : '999999999'
    }
  }
  control.name = field.key
  control.required = Boolean(field.required)
  control.value = field.default ?? ''
  label.append(control)
  container.append(label)
}

function showForm() {
  find('#review').hidden = true
  find('[role=alert]').textContent = ''
  form.hidden = false
  find('h2').textContent = current.name
  find('h2').focus({preventScroll: true})
}

function choose(project) {
  current = project
  for (const tab of find('nav').children) tab.setAttribute('aria-pressed', tab.value === project.id)
  const fields = find('#fields'), advanced = find('#options')
  fields.replaceChildren()
  advanced.replaceChildren()
  find('#description').textContent = project.description
  for (const field of project.configuration) {
    if (field.type !== 'secret') addField(field.advanced ? advanced : fields, field)
  }
  if (project.endpoint) addField(advanced, {key:'HOST_PORT', label:'Local port for this example', type:'number', default:18765, required:true})
  find('#advanced').hidden = !advanced.childElementCount
  find('#advanced').open = false
  showForm()
  if (!fields.childElementCount) review()
}

function review() {
  const answers = Object.fromEntries(new FormData(form))
  const port = Number(answers.HOST_PORT)
  delete answers.HOST_PORT
  let output
  try {
    output = render(current, answers, port)
  } catch (error) {
    find('[role=alert]').textContent = error.message
    return
  }
  const dl = find('dl')
  dl.replaceChildren()
  const row = (label, value) => dl.append(element('dt',label), element('dd',value))
  row('Services', Object.values(output.services).map(s => s.image).join(', '))
  row('Access', current.endpoint ? (current.web ? 'HTTP' : 'TCP') + ' on 127.0.0.1:' + port + ' · server only' : 'No published port or browser link')
  row('Storage', Object.keys(output.volumes ?? {}).join(', ') || 'No managed volumes')
  for (const field of current.configuration) row(field.label, field.type === 'secret' ? 'Generated during preparation' : answers[field.key])
  const yaml = globalThis.jsyaml.dump(output, { noRefs: true, lineWidth: -1 })
  find('pre').textContent = yaml
  find('#source').open = false
  if (download) URL.revokeObjectURL(download)
  download = URL.createObjectURL(new Blob([yaml], {type:'application/yaml'}))
  find('a').href = download
  find('#edit').hidden = !find('#options').childElementCount && !find('#fields').childElementCount
  form.hidden = true
  find('#review').hidden = false
  find('h2').textContent = 'Review ' + current.name
  find('h2').focus({preventScroll:true})
}

for (const project of projects) {
  const button = element('button',project.name)
  button.value = project.id
  button.onclick = () => choose(project)
  find('nav').append(button)
}
find('#edit').onclick = showForm
form.onsubmit = event => { event.preventDefault(); review() }
form.addEventListener('invalid', event => {
  if (event.target.closest('details')) find('#advanced').open = true
}, true)
choose(projects[0])

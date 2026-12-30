// Shared by the offline review and the CLI. No Docker, filesystem or secret values.
function check(condition, message) {
  if (!condition) throw new Error(message)
}

function entries(value, where) {
  check(value && Object.getPrototypeOf(value) === Object.prototype, 'Expected a mapping for ' + where)
  return Object.entries(value)
}

function mapping(value, allowed, where) {
  const pairs = entries(value, where)
  for (const [key] of pairs) {
    check(allowed ? allowed.includes(key) : /^[a-z][a-z0-9-]{0,62}$/.test(key),
      'Unsupported ' + where + ' key: ' + key)
  }
  return pairs
}

function list(value, max, where) {
  check(Array.isArray(value) && value.length <= max, 'Check list: ' + where)
  return value
}

function plain(value) {
  return typeof value === 'string' && value.length > 0 && value.length <= 300 && !/[\x00-\x1f\x7f$]/.test(value)
}

function inputs(fields) {
  const result = new Map()
  for (const field of list(fields, 32, 'configuration')) {
    mapping(field, ['key', 'type', 'label', 'default', 'options', 'required', 'advanced'], 'field')
    const { key, label, type, options } = field
    check(plain(key) && /^[A-Z][A-Z0-9_]{0,59}$/.test(key) && key !== 'HOST_PORT' &&
      !/^(COMPOSE_|DOCKER_|PATH$|HOME$)/.test(key) && !result.has(key), 'Invalid or duplicate field key')
    check(plain(label) && ['secret', 'select', 'number', 'text'].includes(type), 'Check field ' + key)
    for (const k of ['required', 'advanced']) {
      check(field[k] === undefined || typeof field[k] === 'boolean', 'Expected a boolean for ' + k)
    }
    if (type === 'secret') {
      check(Object.keys(field).length === 3, 'Secrets must be generated without defaults')
    } else {
      check(!field.advanced || field.default !== undefined, 'Advanced fields require a default')
      if (type === 'select') {
        check(list(options, 40, key).length && options.every(plain), 'Check options for ' + key)
      } else check(options === undefined, 'Only select supports options')
      if (field.default !== undefined) validate(field, field.default)
    }
    result.set(key, field)
  }
  return result
}

function validate(field, value) {
  const error = 'Check ' + field.label
  check(typeof value === 'string' || typeof value === 'number', error)
  const text = String(value)
  if (!text && !field.required) return ''
  check(plain(text) && text.trim().length > 0, error)
  if (field.type === 'number') check(/^[1-9][0-9]{0,8}$/.test(text), error)
  if (field.type === 'select') check(field.options.includes(text), error)
  return text
}

function validateDependencies(services) {
  const done = new Set(), visiting = new Set()
  function visit(name) {
    check(Object.hasOwn(services, name) && !visiting.has(name), 'Missing or circular service dependency')
    if (done.has(name)) return
    visiting.add(name)
    for (const dep of services[name].depends_on ?? []) visit(dep)
    visiting.delete(name)
    done.add(name)
  }
  Object.keys(services).forEach(visit)
}

export function inspect({ id, compose, metadata = {} }) {
  mapping(metadata, ['name', 'description', 'web', 'configuration'], 'metadata')
  const { name = id, description = 'No setup questions.', web, configuration = [] } = metadata
  check(plain(name) && plain(description), 'Check the project name and description')
  const fields = inputs(configuration)
  const used = new Set()
  mapping(compose, ['services', 'volumes'], 'project')
  const services = mapping(compose.services, null, 'services')
  check(services.length > 0 && services.length <= 8, 'Expected one to eight services')
  const volumes = mapping(compose.volumes ?? {}, null, 'volumes')
  for (const [, volume] of volumes) mapping(volume, [], 'volume')
  let endpoint
  for (const [service, spec] of services) {
    mapping(spec, ['image', 'restart', 'ports', 'environment', 'volumes', 'depends_on'], service)
    check(plain(spec.image) && /^[a-z0-9][a-z0-9._/-]*:[a-zA-Z0-9_][a-zA-Z0-9_.-]*$/.test(spec.image),
      'Use a tagged image for ' + service)
    check(spec.restart === undefined || ['no', 'on-failure', 'unless-stopped'].includes(spec.restart), 'Unsupported restart policy')
    for (const dep of list(spec.depends_on ?? [], 8, 'dependencies')) check(plain(dep), 'Invalid dependency')
    for (const port of list(spec.ports ?? [], 1, 'ports')) {
      const match = plainPort(port)
      check(!endpoint && match && Number(match[1]) <= 65535, 'Use one loopback port with HOST_PORT')
      endpoint = { service, target: Number(match[1]) }
    }
    for (const mount of list(spec.volumes ?? [], 12, 'mounts')) {
      const pair = typeof mount === 'string' && /^([a-z][a-z0-9-]*):(\/[a-zA-Z0-9_-]+)+$/.exec(mount)
      check(pair && Object.hasOwn(compose.volumes ?? {}, pair[1]), 'Mount a declared named volume only')
    }
    const env = spec.environment === undefined ? {} : spec.environment
    for (const [key, value] of entries(env, 'environment')) {
      check(/^[A-Z][A-Z0-9_]*$/.test(key) && typeof value === 'string', 'Use string environment values')
      const binding = /^\$\{([A-Z][A-Z0-9_]*)\}$/.exec(value)
      const field = binding && fields.get(binding[1])
      check(binding ? field : plain(value), 'Missing or invalid field for ' + key)
      if (/PASSWORD|TOKEN|SECRET|PEPPER|PRIVATE_KEY|API_KEY/.test(key)) {
        check(field?.type === 'secret', 'Use a generated secret for ' + key)
      }
      if (field) used.add(field.key)
    }
  }
  validateDependencies(compose.services)
  check(fields.size === used.size, 'Each field must bind to a service environment variable')
  check(web === undefined || (plain(web) && endpoint?.service === web), 'Web service needs a matching port')
  return { id, name, description, configuration, web, endpoint, compose }
}

function plainPort(value) {
  return typeof value === 'string' && /^127\.0\.0\.1:\$\{HOST_PORT\}:([1-9][0-9]{0,4})$/.exec(value)
}

export function render(project, answers, port) {
  const fields = project.configuration
  const values = new Map()
  mapping(answers, fields.filter(f => f.type !== 'secret').map(f => f.key), 'answer')
  for (const field of fields) {
    const key = field.key
    values.set(key, field.type === 'secret'
      ? '${AUTARK_' + key + ':?missing generated value}'
      : validate(field, answers[key] ?? field.default ?? ''))
  }
  if (project.endpoint) check(Number.isInteger(port) && port >= 1024 && port <= 65535, 'Choose a port from 1024 to 65535')
  const services = {}
  for (const [id, service] of Object.entries(project.compose.services)) {
    const result = { ...service }
    if (service.ports) result.ports = service.ports.map(p => p.replace('${HOST_PORT}', String(port)))
    if (service.environment) {
      result.environment = Object.fromEntries(Object.entries(service.environment).map(([k,v]) =>
        [k, v.startsWith('${') ? values.get(v.slice(2,-1)) : v]))
    }
    services[id] = result
  }
  return { ...project.compose, services }
}

import { readProject, prepare } from './project.js'

const [source, output, port, answers = '{}'] = process.argv.slice(2)
if (!source || !output) {
  console.error('Usage: node cli.js SOURCE NEW_PRIVATE_DIRECTORY [PORT] [ANSWERS_JSON]')
  process.exit(2)
}
try {
  const project = readProject(source)
  prepare(project, output, JSON.parse(answers), Number(port))
  console.log('Prepared', project.id, 'for review. No containers started.')
} catch (error) {
  console.error(error.name === 'YAMLException' || error instanceof SyntaxError
    ? 'Check YAML or answer syntax.' : error.message)
  process.exitCode = 1
}

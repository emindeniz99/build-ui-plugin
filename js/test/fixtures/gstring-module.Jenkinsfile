// For check.test.mjs: modules in """...""" GStrings. Groovy compiles each ${...}
// of DEPLOY as Groovy code, and the arrow function there is not Groovy. TEAM
// inserts one Groovy value on purpose.
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'DEPLOY',
      module: """
export default function mount({ root, ui, runtime: { html, render } }) {
  const branch = ui.value.branch
  render(html`<p>Building \${branch}</p>
    <input value=${branch} onInput=${(e) => ui.setValue({ branch: e.currentTarget.value })} />`, root)
}""")
    uiParameter(
      name: 'TEAM',
      module: """
export default function mount({ root, ui }) {
  root.textContent = 'Team: ${env.TEAM}'
  root.onchange = () => ui.setValue({ team: '${ env.TEAM }' })
}""")
  }
  stages { stage('Show') { steps { echo "${params.DEPLOY}" } } }
}

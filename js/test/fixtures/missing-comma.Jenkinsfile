// For check.test.mjs: no comma after the schema, so Groovy stops at defaultJson.
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'DEPLOY',
      schema: '{"type":"object","properties":{"branch":{"type":"string"}}}'
      defaultJson: '{"branch":"main"}',
      module: 'export default function mount({ root, ui }) { root.onchange = () => ui.setValue({ branch: "main" }) }')
  }
  stages { stage('Show') { steps { echo "${params.DEPLOY}" } } }
}

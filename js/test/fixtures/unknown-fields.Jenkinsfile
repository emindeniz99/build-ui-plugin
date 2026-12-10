// For check.test.mjs: field names Jenkins does not know. A declarative
// Pipeline with one of them does not compile.
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'DEPLOY',
      default: '{"branch":"main"}',
      desciption: 'Pick a branch',
      script: 'main.js',
      module: 'export default function mount({ root, ui }) { root.onchange = () => ui.setValue({ branch: "main" }) }')
  }
  stages {
    stage('Summary') {
      steps {
        uiPanel title: 'Summary', schema: '{"type":"object"}', data: '{"env":"dev"}',
          module: 'export default function mount({ root, ui }) { root.textContent = ui.value.env }'
      }
    }
  }
}

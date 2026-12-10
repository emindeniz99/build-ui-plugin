// Four parameters for check.test.mjs: two defaults that fail the schema, one
// that only a pattern refuses, and one that passes.
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'DEPLOY',
      schema: '''{"type":"object","required":["branch","services"],"properties":{
        "branch":{"type":"string","minLength":1},
        "services":{"type":"array","minItems":1,"items":{"enum":["api","web"]}}}}''',
      defaultJson: '{"branch":"","services":[]}',
      module: 'export default function mount({ root, ui }) { root.onchange = () => ui.setValue({ branch: "main", services: ["api"] }) }')
    uiParameter(
      name: 'TICKET',
      schema: '{"type":"object","required":["ticket"],"properties":{"ticket":{"type":"string","minLength":1}}}',
      module: 'export default function mount({ root, ui }) { root.onchange = () => ui.setValue({ ticket: "OPS-1" }) }')
    uiParameter(
      name: 'VERSION',
      schema: '{"type":"object","properties":{"tag":{"type":"string","pattern":"^v[0-9]+$"}}}',
      defaultJson: '{"tag":"latest"}',
      module: 'export default function mount({ root, ui }) { root.onchange = () => ui.setValue({ tag: "v1" }) }')
    uiParameter(
      name: 'TARGET',
      schema: '{"type":"object","required":["env"],"properties":{"env":{"enum":["dev","prod"]},"ref":{"type":"string","x-git-ref":"branch"}}}',
      defaultJson: '{"env":"dev","ref":"a-branch-only-the-controller-can-look-up"}',
      module: 'export default function mount({ root, ui }) { root.onchange = () => ui.setValue({ env: "prod" }) }')
  }
  stages { stage('Show') { steps { echo "${params.DEPLOY}" } } }
}

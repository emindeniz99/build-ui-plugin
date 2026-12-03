// A Job DSL script for a seed job: a freestyle job with the build step
// "Process Job DSLs" that reads this file from its workspace.
//
// Job DSL builds `uiParameter { ... }` from the plugin's own fields, so each
// field of a Jenkinsfile's uiParameter works here under the same name. The
// jobs have their forms before their first build. An inline form changes when
// the seed runs again; for a form that follows the repository, set formFrom
// instead (jenkins.yaml next to this file does).
//
// Keep the strings in ''' quotes: Groovy then leaves the ${...} of the form's
// JavaScript alone.

pipelineJob('deploy') {
  parameters {
    uiParameter {
      name('DEPLOY')
      description('Where to deploy')
      runtime('preact11-htm3')
      module('''
export default function mount({ root, ui, runtime: { html, render, useState } }) {
  function Form() {
    const [v, setV] = useState(ui.value)
    const set = (next) => { setV(next); ui.setValue(next) }
    return html`
      <label>Environment
        <select value=${v.env} onChange=${(e) => set({ ...v, env: e.currentTarget.value })}>
          <option>dev</option><option>staging</option><option>prod</option>
        </select>
      </label>
      <label class="check">
        <input type="checkbox" checked=${v.dryRun} onChange=${(e) => set({ ...v, dryRun: e.currentTarget.checked })} />
        Dry run
      </label>`
  }
  render(html`<${Form} />`, root)
  return () => render(null, root)
}''')
      css('label { display: grid; gap: .25rem; margin-bottom: .75rem; } .check { display: flex; align-items: center; gap: .5rem; }')
      schema('''{"type":"object","required":["env","dryRun"],"additionalProperties":false,
        "properties":{"env":{"enum":["dev","staging","prod"]},"dryRun":{"type":"boolean"}}}''')
      defaultJson('{"env":"dev","dryRun":true}')
    }
  }
  definition {
    cps {
      // No parameters block here: the seed owns the parameter.
      script('''
pipeline {
  agent none
  stages {
    stage('Deploy') {
      steps { echo "DEPLOY=${params.DEPLOY}" }
    }
  }
}''')
      sandbox()
    }
  }
}

job('smoke-test') {
  parameters {
    uiParameter {
      name('SMOKE')
      runtime('none')
      sandbox(true)
      html('''
<style>.smoke { display: grid; gap: .25rem; max-width: 24rem; }</style>
<label class="smoke">Path to check <input name="path" /></label>
<script type="module">
export default function mount({ root, ui }) {
  const input = root.querySelector('input')
  input.value = ui.value.path
  input.addEventListener('input', () => ui.setValue({ path: input.value }))
}
</script>''')
      schema('''{"type":"object","required":["path"],"additionalProperties":false,
        "properties":{"path":{"type":"string","minLength":1,"maxLength":200}}}''')
      defaultJson('{"path":"/health"}')
    }
  }
  steps {
    shell('echo "SMOKE=$SMOKE"')
  }
}

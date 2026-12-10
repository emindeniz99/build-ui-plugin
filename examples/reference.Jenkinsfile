pipeline {
  agent none
  parameters {
    uiParameter(
      name: 'BUILD_CONFIG',
      schema: '''{ "type": "object", "required": ["branch", "services"], "additionalProperties": false,
        "properties": { "branch": { "type": "string", "minLength": 1 },
          "services": { "type": "array", "minItems": 1, "uniqueItems": true, "items": { "enum": ["api", "worker", "web"] } },
          "deploy": { "type": "boolean" }, "env": { "enum": ["dev", "staging", "prod"] } } }''',
      defaultJson: '{ "branch": "main", "services": ["api"], "deploy": false }',
      css: '''.field { display: grid; gap: .5rem; max-width: 32rem; margin-top: .75rem } .choice { margin-right: 1.25rem }
        .runs { display: grid; gap: .375rem; margin: 0; padding: 0; list-style: none; font-variant-numeric: tabular-nums }
        .runs li::before { content: ""; display: inline-block; width: .5rem; height: .5rem; margin-right: .5rem; border-radius: 50%;
          background: var(--accent-color, #1f6feb) } .runs .ok::before { background: var(--success-color, #1a7f37) } .runs .bad::before { background: var(--error-color, #cf222e) }''',
      module: '''
export default function mount({ root, ui, runtime: { html, render, useState, useEffect } }) {
  const Section = ({ title, children }) => html`<fieldset><legend>${title}</legend>${children}</fieldset>`
  function App() {
    const [c, setC] = useState(ui.value)
    const [runs, setRuns] = useState([])
    const [error, setError] = useState(null)
    useEffect(() => { ui.query('jenkinsRuns', { job: ui.job, limit: 3 }).then(setRuns, (e) => setError(e.message)) }, [])
    const set = (patch) => {
      const next = { ...c, ...patch }
      if (!next.deploy) delete next.env
      else next.env = next.env || 'dev'
      setC(next)
      ui.setValue(next)
    }
    const toggle = (s) => set({ services: c.services.includes(s) ? c.services.filter((x) => x !== s) : [...c.services, s] })
    return html`
      <${Section} title="Source">
        <label class="field">Branch <input name="branch" value=${c.branch} onInput=${(e) => set({ branch: e.currentTarget.value })} /></label>
      <//>
      <${Section} title="Services">
        ${['api', 'worker', 'web'].map((s) => html`<label class="choice"><input type="checkbox" name=${s}
          checked=${c.services.includes(s)} onChange=${() => toggle(s)} /> ${s}</label>`)}
      <//>
      <${Section} title="Deploy">
        <label><input type="checkbox" name="deploy" checked=${c.deploy} onChange=${(e) => set({ deploy: e.currentTarget.checked })} /> Deploy</label>
        ${c.deploy && html`<label class="field">Environment <select name="env" value=${c.env} onChange=${(e) => set({ env: e.currentTarget.value })}>
          ${['dev', 'staging', 'prod'].map((e) => html`<option>${e}</option>`)}</select></label>`}
      <//>
      <${Section} title="Recent builds">
        ${error && html`<p role="alert">Could not load the recent builds: ${error}</p>`}
        <ul class="runs">${runs.map((r) => html`<li class=${r.result === 'SUCCESS' ? 'ok' : r.result ? 'bad' : ''}>#${r.number} ${r.result || 'running'}</li>`)}</ul>
      <//>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
  }
  stages {
    stage('Build') {
      steps { echo "BUILD_CONFIG=${params.BUILD_CONFIG}" }
    }
  }
}

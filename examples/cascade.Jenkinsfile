// Dependent options: the cluster select lists only the clusters of the chosen
// environment. The schema's enum is the one list of allowed pairs, so the
// controller refuses any other pair on every path that starts a build.
// docs/cookbook.md explains it.
pipeline {
  agent none
  parameters {
    uiParameter(
      name: 'TARGET',
      description: 'Where to deploy',
      schema: '''{
        "type": "object",
        "required": ["target"],
        "additionalProperties": false,
        "properties": {
          "target": {
            "enum": [
              "dev/dev-1",
              "staging/staging-eu",
              "staging/staging-us",
              "production/prod-eu-1",
              "production/prod-eu-2",
              "production/prod-us-1"
            ]
          }
        }
      }''',
      defaultJson: '{"target": "dev/dev-1"}',
      css: '''.cascade { display: grid; gap: .75rem; max-width: 24rem }
        .cascade label { display: grid; gap: .25rem }''',
      module: '''
export default function mount({ root, ui, runtime: { html, render, useState } }) {
  // "staging/staging-eu" becomes { staging: ['staging-eu', ...] }, in the schema's order.
  const pairs = ui.schema.properties.target.enum
  const clusters = {}
  for (const pair of pairs) {
    const [environment, cluster] = pair.split('/')
    clusters[environment] = [...(clusters[environment] || []), cluster]
  }
  // Start from the stored value only if the schema still allows it.
  const start = pairs.includes(ui.value.target) ? ui.value.target : pairs[0]
  if (start !== ui.value.target) ui.setValue({ target: start })

  function App() {
    const [target, setTarget] = useState(start)
    const [environment, cluster] = target.split('/')
    const choose = (nextEnvironment, nextCluster) => {
      const next = nextEnvironment + '/' + nextCluster
      setTarget(next)
      ui.setValue({ target: next })
    }
    return html`<div class="cascade">
      <label>Environment
        <select name="environment" onChange=${(e) => choose(e.currentTarget.value, clusters[e.currentTarget.value][0])}>
          ${Object.keys(clusters).map((name) => html`<option selected=${name === environment}>${name}</option>`)}
        </select>
      </label>
      <label>Cluster
        <select name="cluster" onChange=${(e) => choose(environment, e.currentTarget.value)}>
          ${clusters[environment].map((name) => html`<option selected=${name === cluster}>${name}</option>`)}
        </select>
      </label>
    </div>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
  }
  stages {
    stage('Deploy') {
      steps {
        script {
          // returnPojo needs the Pipeline Utility Steps plugin; it gives a plain Map.
          def target = readJSON(text: params.TARGET, returnPojo: true).target
          def (environment, cluster) = target.tokenize('/')
          echo "Deploying to cluster ${cluster} in ${environment}"
        }
      }
    }
  }
}

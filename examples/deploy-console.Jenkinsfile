// A deploy console: what ships, where it goes and how, then a review of the
// plan. Every color, border and radius comes from Jenkins's theme variables,
// so it follows the light and dark themes. The history on the cards is this
// job's own deploys, read with jenkinsRuns. Where Jenkins has an ArgoCD
// server named default, each service card also shows the live health and sync
// of the ArgoCD application <service>-<environment>, kept fresh by ui.watch.
pipeline {
  agent none
  parameters {
    uiParameter(
      name: 'ROLLOUT',
      description: 'Ship a change in three steps.',
      schema: '''{ "type": "object", "required": ["ref", "services", "env", "strategy", "canaryPercent"], "additionalProperties": false,
        "properties": {
          "ref": { "type": "string", "minLength": 1, "maxLength": 200 },
          "services": { "type": "array", "minItems": 1, "uniqueItems": true, "items": { "enum": ["api", "web", "worker", "scheduler"] } },
          "env": { "enum": ["dev", "staging", "prod"] },
          "strategy": { "enum": ["rolling", "canary", "blue-green"] },
          "canaryPercent": { "type": "integer", "minimum": 1, "maximum": 50 },
          "note": { "type": "string", "maxLength": 280 } } }''',
      defaultJson: '{ "ref": "main", "services": ["api"], "env": "staging", "strategy": "rolling", "canaryPercent": 10 }',
      css: '''
        .console { container-type: inline-size; display: grid; gap: 2.25rem; max-width: 56rem;
          --c-accent: var(--accent-color, #1f6feb); --c-text: var(--text-color, #1d2330); --c-card: var(--card-background, #fff);
          --c-muted: color-mix(in oklch, var(--text-color-secondary, #667085) 70%, var(--c-text));
          --c-line: var(--card-border-color, #e3e6ee); --c-ok: var(--success-color, #1a7f37); --c-bad: var(--error-color, #cf222e);
          --c-warn: var(--warning-color, #bf8700); --c-tint: color-mix(in oklch, var(--c-text) 5%, var(--c-card));
          --r: var(--table-border-radius, .75rem); --bw: var(--card-border-width, 2px); --t: var(--standard-transition, .25s ease); }
        .mono, .name, .state, .now { font-family: var(--font-family-mono, ui-monospace, monospace); }
        .step { display: grid; gap: 1rem; min-width: 0; margin: 0; padding: 0; border: 0; }
        legend { display: flex; align-items: center; gap: .625rem; margin: 0 0 1rem; padding: 0; font-size: 1.0625rem; font-weight: 600; }
        .num { padding: .2rem .4rem; border-radius: .375rem; background: var(--c-tint); color: var(--c-muted);
          font: 600 .75rem/1 var(--font-family-mono, monospace); }
        .field { display: grid; gap: .5rem; }
        .ref { display: flex; flex-wrap: wrap; align-items: end; gap: .75rem 1rem; }
        .ref .field { width: min(22rem, 100%); min-width: 0; }
        .ref input { width: 100%; font-family: var(--font-family-mono, monospace); }
        .chips { display: flex; flex-wrap: wrap; gap: .375rem; padding-bottom: .3rem; }
        .chip { min-height: 0; padding: .3rem .7rem; border-radius: 2rem; font: .8125rem var(--font-family-mono, monospace); }
        .chip[aria-pressed=true] { background: color-mix(in oklch, var(--c-accent) 14%, var(--c-card)); }

        .tiles { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .75rem; }
        .track { display: grid; gap: .75rem; }
        .tile, .stop, .seg { position: relative; display: block; font-weight: inherit; }
        .tile > input, .stop > input, .seg > input { position: absolute; inset: 0; z-index: 1; width: 100%; height: 100%;
          margin: 0; opacity: 0; cursor: pointer; }
        .tile .face, .stop .face { position: relative; display: grid; align-content: start; gap: .25rem; box-sizing: border-box; height: 100%;
          padding: .875rem 2.75rem .875rem 1rem; background: var(--c-card); border: var(--bw) solid var(--c-line); border-radius: var(--r);
          transition: border-color var(--t), background-color var(--t), box-shadow var(--t); }
        input:hover + .face { border-color: var(--input-border-hover, #9ea6b8); }
        input:checked + .face { border-color: var(--c-accent); background: color-mix(in oklch, var(--c-accent) 6%, var(--c-card)); }
        @media (forced-colors: active) { input:checked + .face, .chip[aria-pressed=true] { outline: 3px solid Highlight; } }
        input:focus-visible + .face, .chip:focus-visible { outline: .2rem solid var(--c-text); outline-offset: 2px; box-shadow: none; }
        .tick { position: absolute; top: .875rem; right: .875rem; display: grid; place-items: center; width: 1.25rem; height: 1.25rem;
          border-radius: 50%; box-shadow: inset 0 0 0 var(--bw) var(--c-line); color: transparent; transition: background-color var(--t), color var(--t); }
        .tick svg { width: .75rem; height: .75rem; fill: none; stroke: currentColor; stroke-width: 2.25; stroke-linecap: round; stroke-linejoin: round;
          visibility: hidden; }
        input:checked + .face .tick { background: var(--c-accent); box-shadow: none; color: var(--button-color--primary, #fff); }
        input:checked + .face .tick svg { visibility: visible; }
        .name { font-size: .9375rem; font-weight: 600; }
        .what, .when { color: var(--c-muted); font-size: .8125rem; }
        .what { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
        .now { display: grid; gap: .125rem; margin-top: .5rem; padding-top: .5rem; border-top: 1px solid var(--c-line); font-size: .75rem; overflow-wrap: anywhere; }
        .now .caption { color: var(--c-muted); font-family: var(--font-family-sans, system-ui); }
        .now .to { font-weight: 700; }
        .cluster { display: flex; align-items: baseline; gap: .4rem; font-family: var(--font-family-sans, system-ui); }
        .env { font-size: .9375rem; font-weight: 600; }
        .state { display: flex; align-items: center; gap: .4rem; margin-top: .25rem; font-size: .8125rem; }
        .dot { flex: none; width: .5rem; height: .5rem; border-radius: 50%; background: var(--c-muted); }
        .dot.ok { background: var(--c-ok); } .dot.bad { background: var(--c-bad); }
        .dot.run { background: var(--c-accent); animation: pulse 1.6s ease-in-out infinite; }
        @keyframes pulse { 50% { opacity: .35; } }
        @container (min-width: 44rem) { .tiles { grid-template-columns: repeat(4, minmax(0, 1fr)); } }
        @container (min-width: 38rem) {
          .track { grid-template-columns: repeat(3, 1fr); gap: 1.5rem; }
          .stop + .stop::before { content: ""; position: absolute; top: 50%; left: -1.5rem; width: 1.5rem; height: var(--bw); background: var(--c-line); }
        }
        .dot.warn { background: var(--c-warn); }
        .note { display: flex; align-items: center; gap: .625rem; margin: 0; padding: .75rem 1rem; border-radius: var(--r); font-size: .875rem;
          background: color-mix(in oklch, var(--c-warn) 14%, var(--c-card)); }
        .note.ok { background: color-mix(in oklch, var(--c-ok) 12%, var(--c-card)); }

        .segments { display: inline-grid; grid-auto-flow: column; grid-auto-columns: 1fr; gap: .25rem; justify-self: start;
          padding: .25rem; background: var(--c-tint); border-radius: calc(var(--r) + .25rem); }
        .seg .face { display: block; padding: .5rem 1.25rem; border-radius: var(--r); text-align: center; font-size: .875rem;
          transition: background-color var(--t), box-shadow var(--t); }
        .seg input:checked + .face { background: var(--c-card); font-weight: 600; box-shadow: 0 1px 3px rgb(0 0 0 / .12), 0 0 0 1px var(--c-line); }
        .about { margin: 0; color: var(--c-muted); font-size: .875rem; }
        .canary { display: grid; gap: .75rem; max-width: 30rem; padding: 1rem 1.25rem; border: var(--bw) solid var(--c-line); border-radius: var(--r); }
        .canary-head { display: flex; align-items: baseline; justify-content: space-between; gap: 1rem; }
        .pct { font-size: 1.75rem; font-weight: 600; line-height: 1; font-variant-numeric: tabular-nums; }
        input[type=range] { width: 100%; margin: 0; accent-color: var(--c-accent); cursor: pointer; }
        .split { display: flex; height: .375rem; overflow: hidden; border-radius: 1rem; background: color-mix(in oklch, var(--c-text) 12%, transparent); }
        .split > span { width: calc(var(--pct) * 1%); background: var(--c-accent); transition: width var(--t); }
        .split-caption { display: flex; justify-content: space-between; color: var(--c-muted); font-size: .75rem; }

        .review { display: grid; gap: 1.125rem; padding: 1.5rem; border-radius: calc(var(--r) + .25rem); background: var(--c-tint); }
        .eyebrow { color: var(--c-muted); font-size: .75rem; font-weight: 600; letter-spacing: .06em; text-transform: uppercase; }
        .headline { margin: 0; font-size: 1.1875rem; line-height: 1.45; font-weight: 450; }
        .headline b { font-weight: 650; }
        .plan { display: grid; gap: .5rem; margin: 0; padding: 0; list-style: none; counter-reset: step; }
        .plan li { display: flex; align-items: center; gap: .75rem; counter-increment: step; font-size: .875rem; }
        .plan li::before { content: counter(step); flex: none; width: 1.5rem; height: 1.5rem; border-radius: 50%; background: var(--c-card);
          box-shadow: inset 0 0 0 1px var(--c-line); font: 600 .75rem/1.5rem var(--font-family-mono, monospace); text-align: center; }
        .count { margin-left: auto; color: var(--c-muted); font-size: .75rem; font-variant-numeric: tabular-nums; }
        .label-row { display: flex; }
        .alert { margin: 0; color: color-mix(in oklch, var(--c-bad) 65%, var(--c-text)); }
        @media (prefers-reduced-motion: reduce) { .console * { transition: none; animation: none; } }''',
      module: '''
const SERVICES = [
  { id: 'api', what: 'Public REST API' },
  { id: 'web', what: 'Customer web app' },
  { id: 'worker', what: 'Queue consumers' },
  { id: 'scheduler', what: 'Scheduled jobs' },
]
const ENVS = [{ id: 'dev', name: 'Development' }, { id: 'staging', name: 'Staging' }, { id: 'prod', name: 'Production' }]
const STRATEGIES = [
  { id: 'rolling', name: 'Rolling', verb: 'Roll out', about: 'Replaces instances one at a time. Needs no extra capacity.' },
  { id: 'canary', name: 'Canary', verb: 'Canary', about: 'Sends a slice of traffic to the new version first, then the rest.' },
  { id: 'blue-green', name: 'Blue-green', verb: 'Blue-green deploy', about: 'Starts a full copy beside the current one, then switches all traffic at once.' },
]
const relative = new Intl.RelativeTimeFormat('en', { numeric: 'auto' })
const and = new Intl.ListFormat('en', { style: 'long', type: 'conjunction' })
function ago(timestamp) {
  const minutes = (timestamp - Date.now()) / 60000
  if (Math.abs(minutes) < 1) return 'just now'
  if (Math.abs(minutes) < 60) return relative.format(Math.round(minutes), 'minute')
  if (Math.abs(minutes) < 1440) return relative.format(Math.round(minutes / 60), 'hour')
  return relative.format(Math.round(minutes / 1440), 'day')
}
const outcome = (run) => run.building ? ['run', 'started'] : run.result === 'SUCCESS' ? ['ok', 'succeeded'] : ['bad', 'failed']
// An argoCdApp answer as a dot and words; an error means ArgoCD has no such application or cannot be asked.
function clusterState(app) {
  if (!app) return ['', 'Checking the cluster…']
  if (app.error) return ['', 'No live status']
  const tone = app.health === 'Healthy' && app.sync === 'Synced' ? 'ok' : app.health === 'Degraded' || app.health === 'Missing' ? 'bad' : 'warn'
  return [tone, `${app.health || 'Unknown'} · ${app.sync || 'Unknown'}`]
}

function plan(c, env) {
  const steps = {
    rolling: [`Replace instances on ${env.name} one at a time`, 'Stop at the first failing health check'],
    canary: [`Send ${c.canaryPercent}% of ${env.name} traffic to the new version`, 'Watch errors and latency for 10 minutes', 'Promote to 100%, or roll back'],
    'blue-green': [`Start the new version beside the current one on ${env.name}`, 'Switch all traffic at once', 'Keep the old version ready for rollback'],
  }
  return [`Build ${c.ref || '…'}`, ...steps[c.strategy]]
}

export default function mount({ root, ui, runtime: { html, render, useState, useEffect } }) {
  const Tick = () => html`<span class="tick" aria-hidden="true"><svg viewBox="0 0 16 16"><path d="M4 8.5l2.5 2.5 5.5-6" /></svg></span>`

  function App() {
    const [c, setC] = useState(ui.value)
    const [runs, setRuns] = useState(null)
    const [error, setError] = useState(null)
    const [argo, setArgo] = useState(false)
    const [cluster, setCluster] = useState({})
    useEffect(() => {
      ui.query('jenkinsRuns', { job: ui.job, limit: 50, parameter: ui.name }).then(setRuns, (e) => setError(e.message))
      // Without an ArgoCD server the cards simply show no live status.
      ui.query('dataSources').then((d) => setArgo(d.argoCdServers.includes('default')), () => {})
    }, [])
    useEffect(() => {
      if (!argo) return
      setCluster({})
      const stops = SERVICES.map((s) => ui.watch('argoCdApp', { app: `${s.id}-${c.env}` },
        (app, e) => setCluster((was) => ({ ...was, [s.id]: app || { error: e.message } }))))
      return () => stops.forEach((stop) => stop())
    }, [argo, c.env])
    const set = (patch) => {
      const next = { ...c, ...patch }
      if (!next.note) delete next.note
      setC(next)
      ui.setValue(next)
    }
    const toggle = (id) => set({ services: SERVICES.map((s) => s.id).filter((s) => (s === id) !== c.services.includes(s)) })

    const deploys = (runs || []).filter((run) => run.config)
    const lastIn = (env) => deploys.find((run) => run.config.env === env)
    const liveIn = (env, service) => deploys.find((run) => run.result === 'SUCCESS' && run.config.env === env && run.config.services.includes(service))
    const refs = [...new Set(deploys.map((run) => run.config.ref))].slice(0, 4)
    const env = ENVS.find((e) => e.id === c.env)
    const strategy = STRATEGIES.find((s) => s.id === c.strategy)
    const staged = deploys.find((run) => run.result === 'SUCCESS' && run.config.env === 'staging' && run.config.ref === c.ref)
    // Unknown is not none: without the history no card says that nothing was deployed.
    const unknown = runs ? null : error ? 'Could not load' : 'Loading…'

    return html`<div class="console">
      ${error && html`<p class="alert" role="alert">Could not load the deploy history: ${error}</p>`}

      <fieldset class="step">
        <legend><span class="num">01</span> What ships</legend>
        <div class="ref">
          <label class="field">Branch or tag
            <input name="ref" value=${c.ref} spellcheck="false" autocomplete="off" onInput=${(e) => set({ ref: e.currentTarget.value })} /></label>
          ${refs.length > 0 && html`<div class="chips" role="group" aria-label="Recently deployed">${refs.map((ref) => html`
            <button key=${ref} type="button" class="chip" data-ref=${ref} aria-pressed=${String(ref === c.ref)} onClick=${() => set({ ref })}>${ref}</button>`)}</div>`}
        </div>
        <div class="tiles">${SERVICES.map((s) => {
          const live = liveIn(c.env, s.id)
          const on = c.services.includes(s.id)
          const [tone, health] = clusterState(cluster[s.id])
          return html`<label key=${s.id} class="tile" data-service=${s.id}>
            <input type="checkbox" name=${'svc-' + s.id} checked=${on} onChange=${() => toggle(s.id)} />
            <span class="face"><${Tick} />
              <span class="name">${s.id}</span>
              <span class="what">${s.what}</span>
              <span class="now">
                <span class="caption">${unknown || (live ? `On ${env.name}` : `Not on ${env.name} yet`)}</span>
                ${live && html`<span class="ver">${on && live.config.ref !== c.ref
                  ? html`${live.config.ref} <span class="to">→ ${c.ref || '…'}</span>`
                  : `${live.config.ref} #${live.number}`}</span>`}
                ${argo && html`<span class="cluster" title=${cluster[s.id]?.error || (cluster[s.id]?.images || []).join(', ')}>
                  <span class=${'dot ' + tone} aria-hidden="true"></span>${health}</span>`}
              </span>
            </span>
          </label>`
        })}</div>
      </fieldset>

      <fieldset class="step">
        <legend><span class="num">02</span> Where</legend>
        <div class="track">${ENVS.map((e) => {
          const last = lastIn(e.id)
          const [dot, word] = last ? outcome(last) : []
          return html`<label key=${e.id} class="stop" data-env=${e.id}>
            <input type="radio" name="env" value=${e.id} checked=${c.env === e.id} onChange=${() => set({ env: e.id })} />
            <span class="face"><${Tick} />
              <span class="env">${e.name}</span>
              <span class="state">${unknown || (last
                ? html`<span class=${'dot ' + dot} aria-hidden="true"></span>${last.config.ref}`
                : 'Nothing deployed yet')}</span>
              ${last && html`<span class="when">#${last.number} ${word} ${ago(last.timestamp)}</span>`}
            </span>
          </label>`
        })}</div>
        ${c.env === 'prod' && !unknown && html`<p class=${staged ? 'note ok' : 'note'}>
          <span class=${staged ? 'dot ok' : 'dot warn'} aria-hidden="true"></span>
          <span>${staged
            ? html`<b>${c.ref}</b> passed staging in #${staged.number}.`
            : html`<b>${c.ref || 'This ref'}</b> has not passed staging yet. Production serves customers.`}</span></p>`}
      </fieldset>

      <fieldset class="step">
        <legend><span class="num">03</span> How</legend>
        <div class="segments">${STRATEGIES.map((s) => html`<label key=${s.id} class="seg" data-strategy=${s.id}>
          <input type="radio" name="strategy" value=${s.id} checked=${c.strategy === s.id} onChange=${() => set({ strategy: s.id })} />
          <span class="face">${s.name}</span></label>`)}</div>
        <p class="about">${strategy.about}</p>
        ${c.strategy === 'canary' && html`<div class="canary">
          <div class="canary-head">
            <label for="canary-percent">Canary traffic</label>
            <output class="pct" for="canary-percent">${c.canaryPercent}%</output>
          </div>
          <input id="canary-percent" type="range" name="canaryPercent" min="1" max="50" value=${c.canaryPercent}
            onInput=${(e) => set({ canaryPercent: Number(e.currentTarget.value) })} />
          <div class="split" aria-hidden="true" style=${{ '--pct': c.canaryPercent }}><span></span></div>
          <div class="split-caption"><span>${c.canaryPercent}% new version</span><span>${100 - c.canaryPercent}% current</span></div>
        </div>`}
      </fieldset>

      <section class="review" aria-label="Review">
        <div class="eyebrow">Review</div>
        <p class="headline">${c.services.length
          ? html`${strategy.verb} <b>${and.format(c.services)}</b> from <b class="mono">${c.ref || '…'}</b> to <b>${env.name}</b>.`
          : 'Pick at least one service to ship.'}</p>
        <ol class="plan">${plan(c, env).map((step) => html`<li key=${step}>${step}</li>`)}</ol>
        <label class="field">
          <span class="label-row">Note for the build log <span class="count">${(c.note || '').length}/280</span></span>
          <textarea name="note" rows="2" maxlength="280" placeholder="Optional" value=${c.note || ''}
            onInput=${(e) => set({ note: e.currentTarget.value })}></textarea>
        </label>
      </section>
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
          def rollout = readJSON(text: params.ROLLOUT)
          def how = rollout.strategy == 'canary' ? "canary at ${rollout.canaryPercent}%" : rollout.strategy
          echo "ROLLOUT=${params.ROLLOUT}"
          echo "Deploying ${rollout.services} from ${rollout.ref} to ${rollout.env}, ${how}"
        }
      }
    }
  }
}

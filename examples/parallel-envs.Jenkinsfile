// Build one branch for several test environments at once. Each environment
// card shows the last build that went there, read from this job's own history
// with jenkinsRuns. Every color, border and radius comes from Jenkins's theme
// variables, so the form follows the light and dark themes.
pipeline {
  agent none
  parameters {
    uiParameter(
      name: 'DEPLOY',
      description: 'Build one branch for several test environments.',
      schema: '''{ "type": "object", "required": ["branch", "envs", "services", "autoDeploy"], "additionalProperties": false,
        "properties": {
          "branch": { "type": "string", "minLength": 1 },
          "envs": { "type": "array", "minItems": 1, "uniqueItems": true,
            "items": { "enum": ["env-1", "env-2", "env-3", "env-4", "env-5", "env-6", "stress-test", "nightly"] } },
          "services": { "type": "array", "minItems": 1, "uniqueItems": true, "items": { "enum": ["api", "worker", "web"] } },
          "autoDeploy": { "type": "boolean" } } }''',
      defaultJson: '{ "branch": "main", "envs": ["env-1"], "services": ["api"], "autoDeploy": true }',
      css: '''
        .console { container-type: inline-size; display: grid; gap: 2.25rem; max-width: 56rem;
          --c-accent: var(--accent-color, #1f6feb); --c-text: var(--text-color, #1d2330); --c-card: var(--card-background, #fff);
          --c-muted: color-mix(in oklch, var(--text-color-secondary, #667085) 70%, var(--c-text));
          --c-line: var(--card-border-color, #e3e6ee); --c-ok: var(--success-color, #1a7f37); --c-bad: var(--error-color, #cf222e);
          --c-tint: color-mix(in oklch, var(--c-text) 5%, var(--c-card));
          --r: var(--table-border-radius, .75rem); --bw: var(--card-border-width, 2px); --t: var(--standard-transition, .25s ease); }
        .mono, .name, .state, .pill .face { font-family: var(--font-family-mono, ui-monospace, monospace); }
        .step { display: grid; gap: 1.25rem; min-width: 0; margin: 0; padding: 0; border: 0; }
        .step > legend { display: flex; align-items: center; gap: .625rem; margin: 0 0 1rem; padding: 0; font-size: 1.0625rem; font-weight: 600; }
        .num { padding: .2rem .4rem; border-radius: .375rem; background: var(--c-tint); color: var(--c-muted);
          font: 600 .75rem/1 var(--font-family-mono, monospace); }
        .field { display: grid; gap: .5rem; }
        .ref { display: flex; flex-wrap: wrap; align-items: end; gap: .75rem 1rem; }
        .ref .field { width: min(22rem, 100%); min-width: 0; }
        .ref input { width: 100%; font-family: var(--font-family-mono, monospace); }
        .chips { display: flex; flex-wrap: wrap; gap: .375rem; padding-bottom: .3rem; }
        .chip { min-height: 0; padding: .3rem .7rem; border-radius: 2rem; font: .8125rem var(--font-family-mono, monospace); }
        .chip[aria-pressed=true] { background: color-mix(in oklch, var(--c-accent) 14%, var(--c-card)); }

        .group { display: grid; gap: .5rem; min-width: 0; margin: 0; padding: 0; border: 0; }
        .group > legend { margin-bottom: .5rem; padding: 0; }
        .pills { display: flex; flex-wrap: wrap; gap: .5rem; }
        .pill, .tile { position: relative; display: block; font-weight: inherit; }
        .pill > input, .tile > input { position: absolute; inset: 0; z-index: 1; width: 100%; height: 100%; margin: 0; opacity: 0; cursor: pointer; }
        .pill .face { display: flex; align-items: center; gap: .5rem; padding: .45rem .9rem .45rem .5rem; font-size: .875rem;
          background: var(--c-card); border: var(--bw) solid var(--c-line); border-radius: 2rem;
          transition: border-color var(--t), background-color var(--t), box-shadow var(--t); }
        .pill .tick { position: static; }
        .tile .face { position: relative; display: grid; align-content: start; gap: .25rem; box-sizing: border-box; height: 100%;
          padding: .875rem 1rem; background: var(--c-card); border: var(--bw) solid var(--c-line); border-radius: var(--r);
          transition: border-color var(--t), background-color var(--t), box-shadow var(--t); }
        input:hover + .face { border-color: var(--input-border-hover, #9ea6b8); }
        input:checked + .face { border-color: var(--c-accent); background: color-mix(in oklch, var(--c-accent) 6%, var(--c-card)); }
        @media (forced-colors: active) { input:checked + .face, .chip[aria-pressed=true] { outline: 3px solid Highlight; } }
        input:focus-visible + .face, .chip:focus-visible, .switch input:focus-visible { outline: .2rem solid var(--c-text); outline-offset: 2px; box-shadow: none; }
        .tick { position: absolute; top: .875rem; right: .875rem; display: grid; place-items: center; width: 1.25rem; height: 1.25rem; flex: none;
          border-radius: 50%; box-shadow: inset 0 0 0 var(--bw) var(--c-line); color: transparent; transition: background-color var(--t), color var(--t); }
        .tick svg { width: .75rem; height: .75rem; fill: none; stroke: currentColor; stroke-width: 2.25; stroke-linecap: round; stroke-linejoin: round;
          visibility: hidden; }
        input:checked + .face .tick { background: var(--c-accent); box-shadow: none; color: var(--button-color--primary, #fff); }
        input:checked + .face .tick svg { visibility: visible; }

        .toolbar { display: flex; flex-wrap: wrap; align-items: center; gap: .5rem; }
        .toolbar input { flex: 1 1 14rem; max-width: 22rem; }
        .toolbar button { min-height: 2.375rem; }
        .count { margin-left: auto; color: var(--c-muted); font-size: .8125rem; font-variant-numeric: tabular-nums; }
        .tiles { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .75rem; }
        @container (min-width: 44rem) { .tiles { grid-template-columns: repeat(4, minmax(0, 1fr)); } }
        .name { padding-right: 2rem; font-size: .9375rem; font-weight: 600; }
        .state { display: flex; align-items: center; gap: .4rem; min-width: 0; font-size: .8125rem; }
        .state .ref { min-width: 0; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
        .none { color: var(--c-muted); }
        .change { font: 700 .8125rem var(--font-family-mono, monospace); overflow-wrap: anywhere; }
        .when { color: var(--c-muted); font-size: .8125rem; }
        .dot { flex: none; width: .5rem; height: .5rem; border-radius: 50%; background: var(--c-muted); }
        .dot.ok { background: var(--c-ok); } .dot.bad { background: var(--c-bad); }
        .dot.run { background: var(--c-accent); animation: pulse 1.6s ease-in-out infinite; }
        @keyframes pulse { 50% { opacity: .35; } }
        .empty { margin: 0; padding: 1.5rem; border: var(--bw) dashed var(--c-line); border-radius: var(--r); color: var(--c-muted); text-align: center; }

        .review { display: grid; gap: 1.125rem; padding: 1.5rem; border-radius: calc(var(--r) + .25rem); background: var(--c-tint); }
        .eyebrow { color: var(--c-muted); font-size: .75rem; font-weight: 600; letter-spacing: .06em; text-transform: uppercase; }
        .headline { margin: 0; font-size: 1.1875rem; line-height: 1.45; font-weight: 450; }
        .headline b { font-weight: 650; }
        .switch { display: flex; align-items: flex-start; gap: .875rem; justify-self: start; cursor: pointer; }
        .switch input { appearance: none; position: relative; flex: none; width: 2.5rem; height: 1.5rem; margin: 0; border-radius: 1rem;
          background: color-mix(in oklch, var(--c-text) 22%, transparent); cursor: pointer; transition: background-color var(--t); }
        .switch input::before { content: ""; position: absolute; top: .1875rem; left: .1875rem; width: 1.125rem; height: 1.125rem; border-radius: 50%;
          background: #fff; box-shadow: 0 1px 2px rgb(0 0 0 / .3); transition: transform var(--t); }
        .switch input:checked { background: var(--c-accent); }
        .switch input:checked::before { transform: translateX(1rem); }
        .switch input:focus { box-shadow: none; }
        @media (forced-colors: active) {
          .switch input { border: 1px solid ButtonText; } .switch input::before { background: ButtonText; }
          .switch input:checked { background: Highlight; } .switch input:checked::before { background: HighlightText; }
        }
        .switch-text { display: grid; gap: .125rem; }
        .switch-text small { color: var(--c-muted); font-size: .8125rem; font-weight: 400; }
        .alert { margin: 0; color: color-mix(in oklch, var(--c-bad) 65%, var(--c-text)); }
        @media (prefers-reduced-motion: reduce) { .console * { transition: none; animation: none; } }''',
      module: '''
const ENVS = ['env-1', 'env-2', 'env-3', 'env-4', 'env-5', 'env-6', 'stress-test', 'nightly']
const SERVICES = ['api', 'worker', 'web']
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
// Lists keep the order of `all`, so the value reads the same whatever order the clicks came in.
const toggle = (all, list, item) => all.filter((x) => (x === item) !== list.includes(x))

export default function mount({ root, ui, runtime: { html, render, useState, useEffect, useMemo } }) {
  const Tick = () => html`<span class="tick" aria-hidden="true"><svg viewBox="0 0 16 16"><path d="M4 8.5l2.5 2.5 5.5-6" /></svg></span>`

  function App() {
    const [c, setC] = useState(ui.value)
    const [search, setSearch] = useState('')
    const [runs, setRuns] = useState(null)
    const [error, setError] = useState(null)
    useEffect(() => {
      ui.query('jenkinsRuns', { job: ui.job, limit: 50, parameter: ui.name }).then(setRuns, (e) => setError(e.message))
    }, [])
    const builds = useMemo(() => (runs || []).filter((run) => run.config), [runs])
    const lastByEnv = useMemo(() => {
      const last = {}
      for (const run of builds) for (const env of run.config.envs || []) last[env] ||= run
      return last
    }, [builds])
    const branches = [...new Set(builds.map((run) => run.config.branch))].slice(0, 4)
    const set = (patch) => { const next = { ...c, ...patch }; setC(next); ui.setValue(next) }
    const shown = ENVS.filter((e) => e.includes(search.trim()))
    // Unknown is not none: without the history no card says that nothing was built.
    const unknown = runs ? null : error ? 'Could not load' : 'Loading…'
    const where = c.envs.length > 4 ? `${c.envs.length} environments` : and.format(c.envs)
    const from = html`<b>${and.format(c.services)}</b> from <b class="mono">${c.branch || '…'}</b>`

    return html`<div class="console">
      ${error && html`<p class="alert" role="alert">Could not load the build history: ${error}</p>`}

      <fieldset class="step">
        <legend><span class="num">01</span> What to build</legend>
        <div class="ref">
          <label class="field">Branch
            <input name="branch" value=${c.branch} spellcheck="false" autocomplete="off" onInput=${(e) => set({ branch: e.currentTarget.value })} /></label>
          ${branches.length > 0 && html`<div class="chips" role="group" aria-label="Recently built">${branches.map((branch) => html`
            <button key=${branch} type="button" class="chip" data-ref=${branch} aria-pressed=${String(branch === c.branch)}
              onClick=${() => set({ branch })}>${branch}</button>`)}</div>`}
        </div>
        <fieldset class="group">
          <legend>Services</legend>
          <div class="pills">${SERVICES.map((s) => html`<label key=${s} class="pill" data-service=${s}>
            <input type="checkbox" name=${'svc-' + s} checked=${c.services.includes(s)} onChange=${() => set({ services: toggle(SERVICES, c.services, s) })} />
            <span class="face"><${Tick} />${s}</span></label>`)}</div>
        </fieldset>
      </fieldset>

      <fieldset class="step">
        <legend><span class="num">02</span> Where</legend>
        <div class="toolbar">
          <input name="search" type="search" aria-label="Filter environments" placeholder="Filter environments" value=${search}
            onInput=${(e) => setSearch(e.currentTarget.value)} />
          <button type="button" name="select-all" onClick=${() => set({ envs: ENVS.filter((e) => c.envs.includes(e) || shown.includes(e)) })}>Select shown</button>
          <button type="button" name="select-none" onClick=${() => set({ envs: c.envs.filter((e) => !shown.includes(e)) })}>Clear shown</button>
          <span class="count">${c.envs.length} of ${ENVS.length} selected</span>
        </div>
        ${shown.length === 0 ? html`<p class="empty">No environment matches “${search.trim()}”.</p>` : html`<div class="tiles">${shown.map((env) => {
          const last = lastByEnv[env]
          const [dot, word] = last ? outcome(last) : []
          const on = c.envs.includes(env)
          return html`<label key=${env} class="tile" data-env=${env}>
            <input type="checkbox" name=${env} checked=${on} onChange=${() => set({ envs: toggle(ENVS, c.envs, env) })} />
            <span class="face"><${Tick} />
              <span class="name">${env}</span>
              <span class="state">${unknown || (last
                ? html`<span class=${'dot ' + dot} aria-hidden="true"></span><span class="ref" title=${last.config.branch}>${last.config.branch}</span>`
                : html`<span class="none">Nothing built yet</span>`)}</span>
              ${on && last && last.config.branch !== c.branch && html`<span class="change">→ ${c.branch || '…'}</span>`}
              ${last && html`<span class="when">#${last.number} ${word} ${ago(last.timestamp)}</span>`}
            </span>
          </label>`
        })}</div>`}
      </fieldset>

      <section class="review" aria-label="Review">
        <div class="eyebrow">Review</div>
        <p class="headline">${!c.services.length ? 'Pick at least one service.' : !c.envs.length ? 'Pick at least one environment.'
          : c.autoDeploy ? html`Build ${from}, then deploy to <b>${where}</b>.` : html`Build ${from} for <b>${where}</b>, without deploying.`}</p>
        <label class="switch">
          <input type="checkbox" role="switch" name="autoDeploy" checked=${c.autoDeploy} onChange=${(e) => set({ autoDeploy: e.currentTarget.checked })} />
          <span class="switch-text">Deploy after the build
            <small>${c.autoDeploy ? 'Each environment you picked gets the new build.' : 'Only builds. The environments keep what they run.'}</small></span>
        </label>
      </section>
    </div>`
  }

  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
  }
  stages {
    stage('Build and deploy') {
      steps {
        script {
          def deploy = readJSON(text: params.DEPLOY)
          echo "DEPLOY=${params.DEPLOY}"
          echo "Building ${deploy.services} from ${deploy.branch} for ${deploy.envs}"
        }
      }
    }
  }
}

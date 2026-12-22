// Cut a release: pick the branch to build and the tag to count the next version
// from, see the tag the build will create, or type a special version instead.
// The controller rejects a branch or tag that the repository does not have (x-git-ref).
// Colors, borders and radii come from Jenkins's theme variables.
pipeline {
  agent any
  parameters {
    uiParameter(
      name: 'RELEASE',
      description: 'Tag a new version.',
      schema: '''{ "type": "object", "required": ["branch", "baseTag", "bump"], "additionalProperties": false,
        "properties": {
          "branch": { "type": "string", "x-git-ref": "branch" },
          "baseTag": { "type": "string", "x-git-ref": "tag" },
          "bump": { "enum": ["patch", "minor", "major"] },
          "override": { "type": "string", "pattern": "^[0-9A-Za-z.+-]{1,40}$" } } }''',
      // Change "main" and "v1.0.0" to a branch and a tag of your repository: every copy of
      // this form opens on them, and Jenkins refuses the submitted value while one of them
      // names a ref the repository does not have.
      defaultJson: '{ "branch": "main", "baseTag": "v1.0.0", "bump": "patch" }',
      css: '''
        .console { container-type: inline-size; display: grid; gap: 2.25rem; max-width: 56rem;
          --c-accent: var(--accent-color, #1f6feb); --c-text: var(--text-color, #1d2330); --c-card: var(--card-background, #fff);
          --c-muted: color-mix(in oklch, var(--text-color-secondary, #667085) 70%, var(--c-text));
          --c-line: var(--card-border-color, #e3e6ee); --c-bad: var(--error-color, #cf222e);
          --c-tint: color-mix(in oklch, var(--c-text) 5%, var(--c-card));
          --r: var(--table-border-radius, .75rem); --bw: var(--card-border-width, 2px); --t: var(--standard-transition, .25s ease); }
        .mono, .next, .jump, select, input[name=override] { font-family: var(--font-family-mono, ui-monospace, monospace); }
        .step { display: grid; gap: 1.25rem; min-width: 0; margin: 0; padding: 0; border: 0; }
        legend { display: flex; align-items: center; gap: .625rem; margin: 0 0 1rem; padding: 0; font-size: 1.0625rem; font-weight: 600; }
        .num { padding: .2rem .4rem; border-radius: .375rem; background: var(--c-tint); color: var(--c-muted);
          font: 600 .75rem/1 var(--font-family-mono, monospace); }
        .field { display: grid; gap: .5rem; align-content: start; }
        .pair { display: grid; gap: 1rem; }
        .pair select { width: 100%; }
        @container (min-width: 36rem) { .pair { grid-template-columns: 1fr 1fr; } }

        .bumps { display: grid; gap: .75rem; transition: opacity var(--t); }
        .bumps.off { opacity: .45; }
        @container (min-width: 36rem) { .bumps { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
        .bump { position: relative; display: block; font-weight: inherit; }
        .bump > input { position: absolute; inset: 0; z-index: 1; width: 100%; height: 100%; margin: 0; opacity: 0; cursor: pointer; }
        .bump .face { position: relative; display: grid; gap: .25rem; box-sizing: border-box; height: 100%; padding: .875rem 2.75rem .875rem 1rem;
          background: var(--c-card); border: var(--bw) solid var(--c-line); border-radius: var(--r);
          transition: border-color var(--t), background-color var(--t), box-shadow var(--t); }
        input:hover + .face { border-color: var(--input-border-hover, #9ea6b8); }
        input:checked + .face { border-color: var(--c-accent); background: color-mix(in oklch, var(--c-accent) 6%, var(--c-card)); }
        @media (forced-colors: active) { input:checked + .face { outline: 3px solid Highlight; } }
        input:focus-visible + .face { outline: .2rem solid var(--c-text); outline-offset: 2px; }
        .tick { position: absolute; top: .875rem; right: .875rem; display: grid; place-items: center; width: 1.25rem; height: 1.25rem;
          border-radius: 50%; box-shadow: inset 0 0 0 var(--bw) var(--c-line); color: transparent; transition: background-color var(--t), color var(--t); }
        .tick svg { width: .75rem; height: .75rem; fill: none; stroke: currentColor; stroke-width: 2.25; stroke-linecap: round; stroke-linejoin: round;
          visibility: hidden; }
        input:checked + .face .tick { background: var(--c-accent); box-shadow: none; color: var(--button-color--primary, #fff); }
        input:checked + .face .tick svg { visibility: visible; }
        .kind { font-size: .9375rem; font-weight: 600; }
        .next { font-size: 1.25rem; font-weight: 600; font-variant-numeric: tabular-nums; }
        .about, .hint { color: var(--c-muted); font-size: .8125rem; }
        .hint { margin: 0; }
        .hint.bad { color: color-mix(in oklch, var(--c-bad) 65%, var(--c-text)); }
        input[name=override] { width: min(22rem, 100%); }

        .review { display: grid; gap: .75rem; padding: 1.5rem; border-radius: calc(var(--r) + .25rem); background: var(--c-tint); }
        .eyebrow { color: var(--c-muted); font-size: .75rem; font-weight: 600; letter-spacing: .06em; text-transform: uppercase; }
        .jump { display: flex; flex-wrap: wrap; align-items: baseline; gap: .25rem 1rem; font-variant-numeric: tabular-nums; }
        .jump .from { color: var(--c-muted); font-size: 1.25rem; }
        .jump .arrow { color: var(--c-muted); font-size: 1.25rem; }
        .jump .to { font-size: 2.25rem; font-weight: 650; line-height: 1.1; letter-spacing: -.01em; overflow-wrap: anywhere; }
        .caption { margin: 0; font-size: .9375rem; }
        .alert { margin: 0; color: color-mix(in oklch, var(--c-bad) 65%, var(--c-text)); }
        @media (prefers-reduced-motion: reduce) { .console * { transition: none; } }''',
      module: '''
const BUMPS = [
  { id: 'patch', name: 'Patch', about: 'Fixes only' },
  { id: 'minor', name: 'Minor', about: 'New features, nothing breaks' },
  { id: 'major', name: 'Major', about: 'Breaking changes' },
]
const VERSION = /^[0-9A-Za-z.+-]{1,40}$/
const next = (tag, bump) => {
  const m = /^v?(\\d+)\\.(\\d+)\\.(\\d+)$/.exec(tag)
  if (!m) return null
  const [major, minor, patch] = m.slice(1).map(Number)
  if (bump === 'major') return `v${major + 1}.0.0`
  if (bump === 'minor') return `v${major}.${minor + 1}.0`
  return `v${major}.${minor}.${patch + 1}`
}

export default function mount({ root, ui, runtime: { html, render, useState, useEffect } }) {
  const Tick = () => html`<span class="tick" aria-hidden="true"><svg viewBox="0 0 16 16"><path d="M4 8.5l2.5 2.5 5.5-6" /></svg></span>`

  function App() {
    const [c, setC] = useState(ui.value)
    const [refs, setRefs] = useState(null)
    const [error, setError] = useState(null)
    // Whether the repository has a ref the lists lack: 'yes', 'no' or 'unknown', by "branches name" or "tags name".
    const [found, setFound] = useState({})
    useEffect(() => {
      ui.query('gitRefs', { job: ui.job, tags: 'v*', sort: 'version-desc', limit: 50 })
        .then(setRefs, (e) => setError(e.message))
    }, [])
    const set = (patch) => {
      const next = { ...c, ...patch }
      if (!next.override) delete next.override
      setC(next)
      ui.setValue(next)
    }
    // Each list holds at most 50 refs, and only v* tags, while Jenkins accepts any branch or tag the
    // repository has. So a value the list lacks is not missing yet: the form asks for that name alone.
    const lacks = (list, value) => !!refs && !!value && !refs[list].some((r) => r.name === value)
    useEffect(() => {
      const asking = new AbortController()
      for (const [list, value] of [['branches', c.branch], ['tags', c.baseTag]]) {
        const key = list + ' ' + value
        if (!lacks(list, value) || key in found) continue
        // search is a substring, so the answer can hold other names; total says whether it holds them all.
        ui.query('gitRefs', { job: ui.job, search: value, limit: 1000 }, { signal: asking.signal }).then(
          (a) => setFound((f) => ({ ...f, [key]: a[list].some((r) => r.name === value) ? 'yes'
            : a.total[list] > a[list].length ? 'unknown' : 'no' })),
          () => asking.signal.aborted || setFound((f) => ({ ...f, [key]: 'unknown' })))
      }
      return () => asking.abort()
    }, [refs, c.branch, c.baseTag])
    // 'listed', or what the repository said about a value the list lacks (undefined while it is asked).
    const state = (list, value) => lacks(list, value) ? found[list + ' ' + value] : 'listed'
    const states = { branch: state('branches', c.branch), baseTag: state('tags', c.baseTag) }
    // Unknown is not none: without the lists each select says so and keeps the value it has.
    // A value the list does not have stays in the select, so it never shows one ref and sends another.
    const options = (list, value) => !refs ? html`<option value=${value}>${error ? 'Could not load' : 'Loading…'}</option>`
      : [list.some((r) => r.name === value) || html`<option key="" value=${value}>${value} (not in the list)</option>`,
        ...list.map((r) => html`<option key=${r.name}>${r.name}</option>`)]
    // Under a select whose value the list lacks: what Jenkins will do with it, only as far as the repository said.
    const noteId = (name) => states[name] === 'no' ? name + '-gone' : states[name] === 'unknown' ? name + '-unchecked' : null
    const note = (name, kind) => states[name] === 'no'
      ? html`<p class="hint bad" id=${noteId(name)}>Jenkins refuses a ${kind} the repository does not have. Pick one from the list.</p>`
      : states[name] === 'unknown'
        ? html`<p class="hint" id=${noteId(name)}>This ${kind} is not in the list. Jenkins checks it when you build.</p>`
        : null
    // The review promises a build only while neither ref is missing or still being asked about.
    const promised = Object.values(states).every((s) => s === 'listed' || s === 'yes' || s === 'unknown')
    const target = c.override || next(c.baseTag, c.bump)
    const badOverride = c.override && !VERSION.test(c.override)

    return html`<div class="console">
      ${error && html`<p class="alert" role="alert">Could not load the branches and tags: ${error}</p>`}

      <fieldset class="step">
        <legend><span class="num">01</span> Start from</legend>
        <div class="pair">
          <div class="field">
            <label class="field">Branch to build
              <select name="branch" value=${c.branch} disabled=${!refs} aria-describedby=${noteId('branch')}
                onChange=${(e) => set({ branch: e.currentTarget.value })}>
                ${options(refs?.branches, c.branch)}</select></label>
            ${note('branch', 'branch')}
          </div>
          <div class="field">
            <label class="field">Count from tag
              <select name="baseTag" value=${c.baseTag} disabled=${!refs} aria-describedby=${noteId('baseTag')}
                onChange=${(e) => set({ baseTag: e.currentTarget.value })}>
                ${options(refs?.tags, c.baseTag)}</select></label>
            ${note('baseTag', 'tag')}
          </div>
        </div>
      </fieldset>

      <fieldset class="step">
        <legend><span class="num">02</span> Next version</legend>
        <div class=${c.override ? 'bumps off' : 'bumps'}>${BUMPS.map((b) => html`<label key=${b.id} class="bump" data-bump=${b.id}>
          <input type="radio" name="bump" value=${b.id} checked=${c.bump === b.id} onChange=${() => set({ bump: b.id })} />
          <span class="face"><${Tick} />
            <span class="kind">${b.name}</span>
            <span class="next">${next(c.baseTag, b.id) || '–'}</span>
            <span class="about">${b.about}</span>
          </span></label>`)}</div>
        <div class="field">
          <label class="field">Or a special version
            <input name="override" placeholder="for example 1.0.nightly-rc" spellcheck=${false} autocomplete="off" value=${c.override || ''}
              onInput=${(e) => set({ override: e.currentTarget.value.trim() })} /></label>
          <p class=${badOverride ? 'hint bad' : 'hint'}>${badOverride
            ? 'Use at most 40 letters, digits, dots, plus and minus signs.'
            : 'Replaces the counted version. Leave it empty to use the bump.'}</p>
        </div>
      </fieldset>

      <section class="review" aria-label="Review">
        <div class="eyebrow">Review</div>
        <div class="jump">
          ${!c.override && html`<span class="from">${c.baseTag}</span><span class="arrow" aria-hidden="true">→</span>`}
          <output name="next-tag" class="to">${target || '–'}</output>
        </div>
        ${promised && html`<p class="caption">${target
          ? html`Builds <b class="mono">${c.branch}</b> and tags it <b class="mono">${target}</b>.`
          : html`<b class="mono">${c.baseTag}</b> is not vX.Y.Z, so no version can be counted from it. Type a special version.`}</p>`}
      </section>
    </div>`
  }

  render(html`<${App} />`, root)
  return () => render(null, root)
}''')
  }
  stages {
    stage('Release') {
      steps {
        // Load this Jenkinsfile with "Pipeline script from SCM"; the checkout
        // is what tells gitRefs which repository to list.
        checkout scm
        echo "RELEASE=${params.RELEASE}"
      }
    }
  }
}

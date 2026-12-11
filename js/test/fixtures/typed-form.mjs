// @ts-check
// A form module typed with build-ui.d.ts, as docs/tools.md shows it.

/** @typedef {{ branch: string, tag?: string }} Config */

/** @type {import('../../types/build-ui').MountFor<'preact11-htm3', Config>} */
export default function mount({ root, ui, runtime: { html, render, useState, useEffect }, signal }) {
  function App() {
    const [config, setConfig] = useState(ui.value)
    const [tags, setTags] = useState(/** @type {string[]} */ ([]))
    const [latest, setLatest] = useState(0)
    useEffect(() => {
      ui.query('gitRefs', { job: ui.job, tags: 'v*', sort: 'version-desc' }, { signal })
        .then((refs) => setTags(refs.tags.map((t) => t.name)), () => {})
      // The paging example of docs/data-providers.md: one repository, a search, a page, and whether another exists.
      ui.query('gitRefs', { job: ui.job, repository: '*/tools.git', tags: 'v*', search: 'rc',
        sort: 'version-desc', offset: 50, limit: 50 })
        .then((page) => 100 < page.total.tags, () => {})
      // Discovery takes no arguments.
      ui.query('dataSources').then(({ argoCdServers }) => argoCdServers.includes('default'), () => {})
      // Fresh data every 30 s; the returned function stops it.
      return ui.watch('jenkinsRuns', { job: ui.job, limit: 1 }, (runs, error) => {
        if (runs) setLatest(runs[0]?.number ?? 0)
        else console.warn(error?.message)
      }, { every: 30_000 })
    }, [])
    const set = (/** @type {Partial<Config>} */ patch) => {
      const next = { ...config, ...patch }
      setConfig(next)
      ui.setValue(next)
    }
    return html`<label>Branch <input value=${config.branch} onInput=${(/** @type {InputEvent} */ e) =>
      set({ branch: /** @type {HTMLInputElement} */ (e.currentTarget).value })} /></label>
      <p>${tags.length} tags, last build #${latest}, schema ${ui.schema?.type ?? 'none'}</p>`
  }
  render(html`<${App} />`, root)
  return () => render(null, root)
}

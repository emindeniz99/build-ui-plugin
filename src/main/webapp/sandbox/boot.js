// build-ui sandbox boot: runs one form's code inside <iframe sandbox="allow-scripts">.
// The frame has an opaque origin: no cookies, no Jenkins API, no access to the page.
// host.js sends everything the form needs in one message that carries a MessagePort;
// after that, all traffic goes over the port. Same mount() contract as on the page.

const { runtime: runtimeId, module: moduleURL } = document.documentElement.dataset;

const pageSheet = new CSSStyleSheet();
pageSheet.replaceSync('body { margin: 0; }');
document.adoptedStyleSheets = [pageSheet];

const baseSheet = new CSSStyleSheet();
// flow-root keeps the children's margins inside the host, so its height is the frame's height.
baseSheet.replaceSync(`
  :host { display: flow-root; color: var(--text-color, inherit); font: inherit; }
  .build-ui-error {
    box-sizing: border-box; max-width: 100%; margin-block: .75rem; padding: .9375rem;
    border: var(--jenkins-border-width, 2px) solid var(--input-border, #c3c8d4); border-radius: var(--form-input-border-radius, .625rem);
    font-size: var(--font-size-sm, .875rem); overflow-wrap: anywhere;
  }
  .build-ui-error strong { color: color-mix(in oklch, var(--error-color, #c00) 65%, var(--text-color, #000)); }
  .build-ui-error details { margin-top: .5rem; }
  .build-ui-error summary { width: fit-content; cursor: pointer; }
  .build-ui-error pre { margin: .5rem 0 0; font-size: inherit; white-space: pre-wrap; }
`);

// Only host.js's sandboxed srcdoc frame has an opaque origin. Framed directly,
// this document would run on Jenkins's origin and take html from any parent.
if (self.origin === 'null') addEventListener('message', function init(e) {
  if (e.source !== parent || e.data?.type !== 'build-ui:init' || !e.ports[0]) return;
  removeEventListener('message', init);
  start(e.data, e.ports[0]);
});

async function start(init, port) {
  const controller = new AbortController();
  const { signal } = controller;
  const waiting = new Map();
  let cleanup = null;
  let value = init.value;
  let next = 0;
  let shadow;
  let refused;

  port.onmessage = ({ data }) => {
    if (data?.type === 'answer' && waiting.has(data.id)) {
      const { resolve, reject } = waiting.get(data.id);
      waiting.delete(data.id);
      if (data.ok) resolve(data.body); else reject(new Error(data.error, { cause: data.cause }));
    } else if (data?.type === 'theme') {
      applyTheme(data.theme);
    } else if (data?.type === 'unmount' && !signal.aborted) {
      controller.abort();
      if (typeof cleanup === 'function') cleanup();
    }
  };

  port.postMessage({ type: 'started' });
  applyTheme(init.theme);

  const ui = {
    name: init.name,
    job: init.job,
    schema: init.schema,
    get value() { return value; },
    setValue(nextValue) {
      // As host.js: once the host has given the form up, the value is no longer the form's to set.
      if (signal.aborted) return;
      refused?.remove();
      if (nextValue === undefined) {
        // As host.js does on the page. Without the throw the host kept the old value and said nothing.
        const message = 'ui.setValue(undefined): JSON has no undefined, so the value stays as it was. Pass null or {} instead.';
        refused = errorBox('This form has an error, so its value did not change.', 'Tell whoever maintains this job.', message);
        shadow.append(refused);
        throw new TypeError(message);
      }
      value = nextValue;
      port.postMessage({ type: 'setValue', json: JSON.stringify(nextValue) });
    },
    query(provider, args = {}, options = {}) {
      const s = signal.aborted ? signal : options.signal || signal;
      return new Promise((resolve, reject) => {
        if (s.aborted) { reject(s.reason); return; }
        const id = ++next;
        waiting.set(id, { resolve, reject });
        s.addEventListener('abort', () => { if (waiting.delete(id)) reject(s.reason); }, { once: true });
        port.postMessage({ type: 'query', id, provider, args: JSON.parse(JSON.stringify(args)) });
      });
    },
    watch: (id, args, onAnswer, options) => watch(ui.query, signal, id, args, onAnswer, options),
  };

  // Not every browser's own message names the file that did not load. An error of the module's own code stays as it is.
  const load = (url) => import(url).catch((e) => { throw e instanceof TypeError && /\bmodule\b/.test(e.message) ? new Error(`could not load ${url}: ${e.message}`) : e; });
  try {
    const [runtime, job] = await Promise.all([
      runtimeId === 'none' ? {} : load(new URL(`runtimes/${runtimeId}.js`, import.meta.url).href),
      moduleURL ? load(moduleURL) : null,
    ]);
    const host = document.createElement('div');
    document.body.append(host);
    shadow = host.attachShadow({ mode: 'open' });
    // init.base is jenkins-look.css, Jenkins's look for plain elements, as on the page.
    const sheets = [baseSheet];
    for (const text of [init.base, init.css]) {
      if (!text) continue;
      const sheet = new CSSStyleSheet();
      sheet.replaceSync(text);
      sheets.push(sheet);
    }
    shadow.adoptedStyleSheets = sheets;
    const root = document.createElement('div');
    root.className = 'build-ui-container';
    if (init.html) root.innerHTML = init.html;
    shadow.replaceChildren(root);
    // The page's sticky Build bar covers the frame too, and only the page can scroll the field clear of it.
    shadow.addEventListener('focusin', (e) => {
      const t = e.composedPath()[0];
      if (!t.matches(':focus-visible')) return;
      const { top, bottom } = t.getBoundingClientRect();
      port.postMessage({ type: 'focus', top, bottom });
    });
    new ResizeObserver(() => port.postMessage({ type: 'height', height: host.getBoundingClientRect().height })).observe(host);

    const mount = job ? job.default : runtime.mount;
    if (typeof mount !== 'function') {
      throw new Error(job ? 'the module has no default export function mount()' : `runtime ${runtimeId} needs a module`);
    }
    const result = await mount({ root, ui, runtime, signal });
    if (signal.aborted) {
      if (typeof result === 'function') result();
      return;
    }
    cleanup = result;
    port.postMessage({ type: 'mounted' });
  } catch (error) {
    port.postMessage({ type: 'error', message: error && error.message ? error.message : String(error) });
  }
}

// The page's theme: its custom properties and text style. The names of the last one that this one lacks go.
let themed = [];
function applyTheme(theme = {}) {
  // font-size goes on body: Jenkins leaves the root at the browser's size, so rem means the same here as on the page.
  const styleOf = (name) => (name === 'font-size' ? document.body : document.documentElement).style;
  for (const name of themed) if (!(name in theme)) styleOf(name).removeProperty(name);
  themed = Object.keys(theme);
  for (const name of themed) styleOf(name).setProperty(name, theme[name]);
}

// A copy of host.js's: what happened, what the person can do now, and the author's detail in a closed <details>.
function errorBox(what, now, detail) {
  const box = document.createElement('div');
  box.className = 'build-ui-error';
  const said = document.createElement('div');
  said.setAttribute('role', 'alert');
  const strong = document.createElement('strong');
  strong.textContent = what;
  said.append(strong, ` ${now}`);
  const details = document.createElement('details');
  const summary = document.createElement('summary');
  summary.textContent = 'Technical details';
  const pre = document.createElement('pre');
  pre.textContent = detail;
  details.append(summary, pre);
  box.append(said, details);
  return box;
}

// ui.watch, a copy of host.js's so the frame needs no extra file. e2e/watch.spec.mjs drives both.
function watch(ask, signal, id, args, onAnswer, { every = 10_000 } = {}) {
  const stop = new AbortController();
  const s = stop.signal;
  const done = () => stop.abort();
  if (signal.aborted) return done;
  signal.addEventListener('abort', done, { once: true });
  const period = Math.max(Number(every) || 0, 5_000);
  let wait = period;
  let timer;
  const run = async () => {
    if (document.hidden) {
      document.addEventListener('visibilitychange', run, { once: true, signal: s });
      return;
    }
    let answer;
    let error = null;
    try {
      answer = await ask(id, args, { signal: s });
      wait = period;
    } catch (e) {
      error = e;
      wait = Math.min(wait * 2, 300_000);
    }
    if (s.aborted) return;
    timer = setTimeout(run, wait);
    onAnswer(answer, error);
  };
  s.addEventListener('abort', () => { clearTimeout(timer); signal.removeEventListener('abort', done); }, { once: true });
  run();
  return done;
}

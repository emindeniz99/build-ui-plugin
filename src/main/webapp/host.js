// build-ui host: mounts each job module into its parameter on the page.
// Contract: export default async function mount({ root, ui, runtime, signal }) -> cleanup
// The textarea next to the root is what the form submits; ui.setValue writes it.

// In a function, and started once per page: Jenkins core loads the scripts of lazily rendered markup (its in-page
// Build dialog) as classic scripts, once per tag. There a top-level `const rootURL` collides with core's global.
(() => {
if (window.buildUiHost) return;
window.buildUiHost = true;

const head = document.head.dataset;
const rootURL = head.rooturl || '';
const resURL = head.resurl || rootURL;
const contentURL = `${rootURL}/build-ui/`;
const runtimeURL = (id) => `${resURL}/plugin/build-ui/runtimes/${id}.js`;

const baseSheet = new CSSStyleSheet();
baseSheet.replaceSync(`
  :host { display: block; color: var(--text-color, inherit); font: inherit; }
  /* Jenkins 2.541 --error-color is under 4.5:1 on its background; mixing in the text color keeps the hue and passes, in light and dark themes. */
  .build-ui-error { color: color-mix(in oklch, var(--error-color, #c00) 65%, var(--text-color, #000)); }
  .build-ui-error, .build-ui-data { white-space: pre-wrap; }
  iframe { display: block; width: 100%; height: 0; border: 0; }
`);
// Jenkins's look for plain inputs, selects, buttons and fieldsets; a form's own css comes after it.
const lookSheet = new CSSStyleSheet();
const lookCss = fetch(`${resURL}/plugin/build-ui/jenkins-look.css`).then((r) => (r.ok ? r.text() : ''), () => '')
  .then((text) => { lookSheet.replaceSync(text); return text; });

// Runtimes marked data-eval compile templates with eval. Enforced CSP blocks it,
// and Alpine then leaves the form blank with only console warnings, so check
// once per page before loading one. In report-only mode the check passes and
// the browser reports it.
let evalBlocked;
function blocksEval() {
  if (evalBlocked === undefined) {
    try { new Function(''); evalBlocked = false; } catch { evalBlocked = true; }
  }
  return evalBlocked;
}

const runtimes = new Map();
function loadRuntime(id) {
  if (id === 'none') return Promise.resolve({});
  // Plain names only: a path here would import any same-origin script.
  if (!/^[a-z0-9][a-z0-9-]*$/.test(id)) return Promise.reject(new Error(`unknown runtime '${id}'`));
  if (!runtimes.has(id)) runtimes.set(id, import(runtimeURL(id)));
  return runtimes.get(id);
}

async function fetchText(key, signal) {
  const res = await fetch(contentURL + key, { signal, credentials: 'same-origin' });
  if (!res.ok) throw new Error(`could not load ${key}: HTTP ${res.status}`);
  return res.text();
}

function parseJson(text, fallback) {
  try { return JSON.parse(text); } catch { return fallback; }
}

// For the form's author. Without the throw the field held the text "undefined".
const NO_UNDEFINED = 'ui.setValue(undefined): JSON has no undefined, so the value stays as it was. Pass null or {} instead.';

function errorBox(text) {
  const box = document.createElement('div');
  box.className = 'build-ui-error';
  box.setAttribute('role', 'alert');
  box.textContent = text;
  return box;
}

function makeUi(el, textarea, signal) {
  let value = parseJson(textarea.value, {});
  let refused;
  const ui = {
    name: el.dataset.name,
    job: el.dataset.job || '',
    schema: el.dataset.schema ? parseJson(el.dataset.schema, null) : null,
    get value() { return value; },
    setValue(next) {
      // Given up (the JSON button, or gone from the page): the field is no longer the form's to write.
      if (signal.aborted) return;
      refused?.remove();
      if (next === undefined) {
        // Under the form, until its next value.
        refused = errorBox(`This form has an error, so its value did not change.\n${NO_UNDEFINED}`);
        el.shadowRoot.append(refused);
        throw new TypeError(NO_UNDEFINED);
      }
      value = next;
      textarea.value = JSON.stringify(next, null, 2);
    },
    query: (id, args = {}, options = {}) => (signal.aborted ? Promise.reject(signal.reason) : query(id, args, options.signal || signal)),
    watch: (id, args, onAnswer, options) => watch(ui.query, signal, id, args, onAnswer, options),
  };
  return ui;
}

// ui.watch: query now, then every `every` ms (at least 5 s); wait while the page is hidden,
// double the wait after a failure (up to 5 min), stop on the returned function or with the form.
function watch(ask, signal, id, args, onAnswer, { every = 10_000 } = {}) {
  const stop = new AbortController();
  const s = stop.signal;
  const done = () => stop.abort();
  // An aborted signal fires no abort event: a watch started after the form went would never stop.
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

async function query(id, args, signal) {
  // encodeURIComponent keeps dots, and fetch resolves a "." or ".." segment: the form would GET another URL of the plugin.
  if (/^\.\.?$/.test(id)) throw new Error(`unknown data provider '${id}'`);
  const url = `${contentURL}query/${encodeURIComponent(id)}?args=${encodeURIComponent(JSON.stringify(args))}`;
  const res = await fetch(url, { signal, credentials: 'same-origin', headers: { Accept: 'application/json' } });
  // Jenkins answers some errors (403, 500, expired session) with HTML.
  const body = parseJson(await res.text(), undefined);
  if (!res.ok || body === undefined) throw new Error(body?.error || `query ${id} failed: HTTP ${res.status}`);
  return body;
}

// Jenkins's .jenkins-input sets display, which beats the hidden attribute, so set both.
function showTextarea(textarea, shown) {
  textarea.hidden = !shown;
  textarea.style.display = shown ? '' : 'none';
}

function showError(el, textarea, error) {
  // A panel's textarea is read-only.
  const what = textarea.readOnly ? 'This panel could not load; its data is shown below.' : 'This form could not load, so edit the JSON value below instead.';
  el.shadowRoot.replaceChildren(errorBox(`${what}\n${error && error.message ? error.message : error}`));
  if (textarea.readOnly) {
    // Nothing to edit there, so the data is indented text and not a small field.
    const data = document.createElement('pre');
    data.className = 'build-ui-data';
    data.setAttribute('role', 'group');
    data.setAttribute('aria-label', `${el.dataset.name} as JSON`);
    const value = parseJson(textarea.value);
    data.textContent = value === undefined ? textarea.value : JSON.stringify(value, null, 2);
    el.shadowRoot.append(data);
  } else {
    showTextarea(textarea, true);
  }
  console.error('[build-ui]', el.dataset.name, error);
}

async function mountOne(el) {
  const textarea = el.parentElement.querySelector('textarea.build-ui-value');
  const controller = new AbortController();
  const { signal } = controller;
  const shadow = el.attachShadow({ mode: 'open' });
  shadow.adoptedStyleSheets = [baseSheet];
  // Until the form is up, one line in place of the JSON field; showError brings the field back.
  const loading = document.createElement('div');
  loading.textContent = `Loading the ${textarea.readOnly ? 'panel' : 'form'}…`;
  shadow.append(loading);
  el.setAttribute('aria-busy', 'true');
  showTextarea(textarea, false);
  // What the user entered survives a submit the controller refuses (design.md 2, rule 7). Before any code loads,
  // drop what other jobs' forms kept.
  const own = `build-ui:${el.dataset.job}:`;
  try {
    for (const k of Object.keys(sessionStorage)) if (k.startsWith('build-ui:') && !k.startsWith(own)) sessionStorage.removeItem(k);
  } catch { /* no storage */ }
  // A kept text that is not JSON was typed in the JSON field, and no form can show it: it goes back there.
  let raw;
  if (el.dataset.job && textarea.form) {
    // One entry per form, named by the path it submits to: Build, an input step and Rebuild can each have a parameter
    // of this name, and one form's load must neither drop nor restore what another kept. A path has no raw '#'.
    // getAttribute: a field named "action" would shadow form.action.
    const key = `${own}${new URL(textarea.form.getAttribute('action') || '', location.href).pathname}#${el.dataset.name}`;
    try {
      const kept = sessionStorage.getItem(key);
      const value = parseJson(kept);
      if (el.dataset.refused != 'true') sessionStorage.removeItem(key);
      else if (kept) textarea.value = (raw = value === undefined) ? kept : JSON.stringify(value, null, 2);
    } catch { /* no storage: the form starts from its default */ }
    // Not on `signal`, which the JSON button aborts with the form: a value entered there is kept too.
    textarea.form.addEventListener('submit', () => {
      // 256 KiB of characters, the most the controller takes.
      try { if (el.isConnected && textarea.value.length <= 262144) sessionStorage.setItem(key, textarea.value); } catch { /* no storage */ }
    });
  }
  // Build pressed while the form loads would send a value nobody has seen. An input step's Abort sends none.
  // Core's in-page Build dialog posts the form with fetch from a submit listener added before this one: the
  // capture phase runs first on the form, and the other listeners must not run.
  textarea.form?.addEventListener('submit', (e) => {
    if (!el.ariaBusy || e.submitter?.name === 'abort') return;
    e.preventDefault();
    e.stopImmediatePropagation();
  }, { signal, capture: true });
  // Characters typed in a field stay out of the page's shortcuts (design.md 2, rule 8).
  el.addEventListener('keydown', (e) => {
    const t = e.composedPath()[0];
    if (e.key?.length === 1 && t instanceof HTMLElement && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName))) e.stopPropagation();
  });
  // A field that takes keyboard focus scrolls clear of the sticky Build bar (design.md 2, rule 9).
  shadow.addEventListener('focusin', (e) => {
    const t = e.composedPath()[0];
    const bar = document.getElementById('bottom-sticker');
    if (!bar || t.tagName === 'IFRAME' || !t.matches(':focus-visible')) return;
    // Twice: while the form is below the window's edge, as on a phone, the bar sits lower than where it then sticks.
    for (let i = 0; i < 2; i++) {
      const over = t.getBoundingClientRect().bottom + 16 - bar.getBoundingClientRect().top;
      if (over > 0) scrollBy({ top: over, behavior: 'instant' });
    }
  });
  let cleanup = null;
  const unmount = () => {
    if (signal.aborted) return;
    controller.abort();
    if (typeof cleanup === 'function') cleanup();
  };
  el.buildUiUnmount = unmount;
  // The way to the JSON field: next to the simpler form the page draws while a form's code waits for approval,
  // and after 5 s of loading.
  let asJson = el.parentElement.querySelector('.build-ui-as-json');
  const toJson = () => {
    unmount();
    shadow.replaceChildren();
    showTextarea(textarea, true);
    textarea.focus();
    asJson?.remove();
    el.removeAttribute('aria-busy');
  };
  if (raw) return toJson();
  asJson?.addEventListener('click', toJson);
  // The button added here goes once the form has mounted: under a working form it would only throw the form away.
  let late;
  setTimeout(() => {
    if (!el.ariaBusy || textarea.readOnly || asJson) return;
    loading.textContent = 'Still loading.';
    el.insertAdjacentHTML('afterend', '<button type="button" class="jenkins-button jenkins-!-margin-top-2">Enter the value as JSON instead</button>');
    asJson = late = el.nextElementSibling;
    asJson.onclick = toJson;
  }, 5000);

  try {
    if (el.dataset.sandbox === 'true') {
      await mountSandboxed(el, textarea, signal);
      loading.remove();
      late?.remove();
      el.dataset.mounted = 'true';
      return;
    }
    const { runtime: runtimeId, module: moduleKey, css: cssKey, html: htmlKey } = el.dataset;
    if (el.dataset.eval === 'true' && blocksEval()) {
      throw new Error(`This form's runtime ${runtimeId} needs eval, which this Jenkins's Content Security Policy blocks.`);
    }
    const [runtime, css, html, job] = await Promise.all([
      loadRuntime(runtimeId),
      cssKey ? fetchText(cssKey, signal) : null,
      htmlKey ? fetchText(htmlKey, signal) : null,
      // Firefox and WebKit hold the page's load, where Jenkins wires Build, for an import in flight. A fetch
      // holds nothing, and the import after it comes from the cache (design.md 2, rule 6).
      moduleKey ? fetchText(moduleKey).then(() => import(contentURL + moduleKey)) : null,
      lookCss,
    ]);
    // Removed while loading: mount would get a signal that has already fired.
    if (signal.aborted) return;
    const sheet = new CSSStyleSheet();
    if (css) sheet.replaceSync(css);
    shadow.adoptedStyleSheets = [baseSheet, lookSheet, sheet];
    const root = document.createElement('div');
    root.className = 'build-ui-container';
    if (html) root.innerHTML = html;
    shadow.replaceChildren(root);

    const mount = job ? job.default : runtime.mount;
    if (typeof mount !== 'function') {
      throw new Error(job ? 'the module has no default export function mount()' : `runtime ${runtimeId} needs a module`);
    }
    const result = await mount({ root, ui: makeUi(el, textarea, signal), runtime, signal });
    if (signal.aborted) {
      if (typeof result === 'function') result();
      return;
    }
    cleanup = result;
    late?.remove();
    el.dataset.mounted = 'true';
  } catch (error) {
    if (!signal.aborted) showError(el, textarea, error);
  } finally {
    el.removeAttribute('aria-busy');
  }
}

// A sandboxed form runs in <iframe sandbox="allow-scripts">: an opaque origin with
// no cookies, no Jenkins API and no access to this page. It gets its data in one
// message carrying a MessagePort, and only that port is listened to afterwards.
async function mountSandboxed(el, textarea, signal) {
  const { runtime, module, css: cssKey, html: htmlKey } = el.dataset;
  const [css, html, doc, base] = await Promise.all([
    cssKey ? fetchText(cssKey, signal) : null,
    htmlKey ? fetchText(htmlKey, signal) : null,
    fetchText(`frame?runtime=${encodeURIComponent(runtime)}${module ? `&module=${encodeURIComponent(module)}` : ''}`, signal),
    lookCss,
  ]);
  const frame = document.createElement('iframe');
  frame.setAttribute('sandbox', 'allow-scripts');
  frame.title = el.dataset.name;
  // srcdoc inherits this page's CSP; under a policy of its own WebKit runs no script here (design.md 13).
  frame.srcdoc = doc;
  const { port1: port, port2 } = new MessageChannel();
  signal.addEventListener('abort', () => { port.postMessage({ type: 'unmount' }); port.close(); });
  await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('the sandboxed form did not start within 30 s')), 30_000);
    const done = (fn, arg) => { clearTimeout(timer); fn(arg); };
    port.onmessage = ({ data }) => {
      if (signal.aborted || !data) return;
      if (data.type === 'mounted') done(resolve);
      else if (data.type === 'error') done(reject, new Error(String(data.message)));
      else if (data.type === 'setValue' && typeof data.json === 'string') {
        try { textarea.value = JSON.stringify(JSON.parse(data.json), null, 2); } catch { /* not JSON: keep the last value */ }
      } else if (data.type === 'height' && Number.isFinite(data.height)) {
        frame.style.height = `${Math.min(Math.max(Math.ceil(data.height), 0), 10_000)}px`;
      } else if (data.type === 'query' && typeof data.provider === 'string') {
        query(data.provider, data.args ?? {}, signal).then(
          (body) => port.postMessage({ type: 'answer', id: data.id, ok: true, body }),
          (e) => port.postMessage({ type: 'answer', id: data.id, ok: false, error: e && e.message ? e.message : String(e) }));
      }
    };
    frame.addEventListener('load', () => {
      frame.contentWindow.postMessage({
        type: 'build-ui:init',
        name: el.dataset.name,
        job: el.dataset.job || '',
        schema: el.dataset.schema ? parseJson(el.dataset.schema, null) : null,
        value: parseJson(textarea.value, {}),
        html,
        css,
        base,
        theme: theme(el),
      }, '*', [port2]);
    }, { once: true });
    // After the loading line, which stays until the form in the frame has mounted.
    el.shadowRoot.append(frame);
  });
}

// Jenkins's theme as computed here: its custom properties and the text style, so the frame matches the page.
function theme(el) {
  const style = getComputedStyle(el);
  const out = {};
  for (const name of style) if (name.startsWith('--')) out[name] = style.getPropertyValue(name);
  for (const name of ['color', 'font-family', 'font-size', 'line-height', 'color-scheme']) out[name] = style.getPropertyValue(name);
  return out;
}

function mountAll() {
  for (const el of document.querySelectorAll('.build-ui-root:not([data-started])')) {
    el.dataset.started = 'true';
    mountOne(el);
  }
}

// Unmount roots that leave the page (for example an input step that completes).
new MutationObserver((records) => {
  for (const record of records) {
    for (const node of record.removedNodes) {
      if (!(node instanceof Element)) continue;
      const roots = node.matches('.build-ui-root') ? [node] : node.querySelectorAll('.build-ui-root');
      for (const el of roots) el.buildUiUnmount?.();
    }
  }
  mountAll();
}).observe(document.body, { childList: true, subtree: true });

// A persisted page sits in the back/forward cache and returns as it was.
window.addEventListener('pagehide', (e) => {
  if (e.persisted) return;
  for (const el of document.querySelectorAll('.build-ui-root')) el.buildUiUnmount?.();
});

mountAll();
})();

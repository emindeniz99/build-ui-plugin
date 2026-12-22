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
// 256 KiB of characters, the most the controller takes.
const MAX_VALUE = 262144;
const runtimeURL = (id) => `${resURL}/plugin/build-ui/runtimes/${id}.js`;

// The box errorBox makes, as Jenkins's neutral .jenkins-alert looks. The sandbox boot script holds a copy.
// Jenkins 2.541 --error-color is under 4.5:1 on its background; mixing in the text color keeps the hue and passes, in light and dark themes.
const ERROR_CSS = `
  .build-ui-error {
    box-sizing: border-box; max-width: 100%; margin-block: .75rem; padding: .9375rem; scroll-margin-block: 5rem;
    border: var(--jenkins-border-width, 2px) solid var(--input-border, #c3c8d4); border-radius: var(--form-input-border-radius, .625rem);
    font-size: var(--font-size-sm, .875rem); overflow-wrap: anywhere;
  }
  .build-ui-error strong { color: color-mix(in oklch, var(--error-color, #c00) 65%, var(--text-color, #000)); }
  .build-ui-error ul { margin: .5rem 0 0; padding-inline-start: 1.25rem; }
  .build-ui-error details { margin-top: .5rem; }
  .build-ui-error summary { width: fit-content; cursor: pointer; }
  .build-ui-error pre { margin: .5rem 0 0; font-size: inherit; white-space: pre-wrap; }
`;
const baseSheet = new CSSStyleSheet();
baseSheet.replaceSync(`
  :host { display: block; color: var(--text-color, inherit); font: inherit; }
  .build-ui-data { white-space: pre-wrap; }
  ${ERROR_CSS}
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
  // Not every browser's own message names the file.
  if (!runtimes.has(id)) runtimes.set(id, import(runtimeURL(id)).catch((e) => { throw new Error(`could not load ${runtimeURL(id)}`, { cause: e.message }); }));
  return runtimes.get(id);
}

// What went wrong between the page and Jenkins, for the person at the form: `status` is 0 when no answer came.
function advice(status) {
  if (!status) return 'Jenkins did not answer. Check your connection, then try again.';
  // Below 400: a login page in place of the answer.
  if (status < 400 || status === 401 || status === 403) return 'Jenkins refused the request. You may have to sign in again, or you may lack a permission.';
  if (status === 404) return 'Jenkins did not find what the form asked for. The form may have changed since this page opened.';
  if ([408, 429, 502, 503, 504].includes(status)) return 'Jenkins is busy or did not answer in time. Try again in a few seconds.';
  return 'Jenkins had an error of its own while it answered.';
}

// Errors that are not about the form's own code, and what showError says for them instead.
const helpful = new WeakMap();

// The error of a request to Jenkins. Its message is for the person at the form, because forms print it; the technical line is
// its cause. `said` is the reason Jenkins gave. About a permission or a limit it helps the person; any other is about the form's code.
function failed(status, detail, said) {
  const error = new Error(said || advice(status), { cause: detail });
  if (!said || [403, 429, 503].includes(status)) helpful.set(error, `${error.message.replace(/\.?$/, '.')} Reload the page to try again.`);
  return error;
}

// A fetch of one of the plugin's own URLs, and its text. An aborted one rejects as fetch does.
async function request(url, what, options) {
  try {
    const res = await fetch(url, { credentials: 'same-origin', ...options });
    return [res, await res.text()];
  } catch (e) {
    throw e instanceof TypeError ? failed(0, `${what}: ${e.message}`) : e;
  }
}

async function fetchText(key, signal) {
  const what = `could not load ${contentURL}${key}`;
  const [res, text] = await request(contentURL + key, what, { signal });
  // Jenkins never redirects these: a login page did.
  if (res.redirected) throw failed(401, `${what}: redirected to ${res.url}`);
  if (!res.ok) throw failed(res.status, `${what}: HTTP ${res.status}`);
  return text;
}

function parseJson(text, fallback) {
  try { return JSON.parse(text); } catch { return fallback; }
}

// For the form's author. Without the throw the field held the text "undefined".
const NO_UNDEFINED = 'ui.setValue(undefined): JSON has no undefined, so the value stays as it was. Pass null or {} instead.';

// A message for the person at the form: what happened, then what they can do now. The technical text is for the form's author
// and waits in a closed <details>. All of it is set as text: it can quote the value or come from the form's code.
function errorBox(what, now, detail) {
  const box = document.createElement('div');
  box.className = 'build-ui-error';
  const said = document.createElement('div');
  said.setAttribute('role', 'alert');
  const strong = document.createElement('strong');
  strong.textContent = what;
  said.append(strong, ` ${now}`);
  box.append(said);
  if (detail) {
    const details = document.createElement('details');
    const summary = document.createElement('summary');
    summary.textContent = 'Technical details';
    const pre = document.createElement('pre');
    pre.textContent = detail;
    details.append(summary, pre);
    box.append(details);
  }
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
        refused = errorBox('This form has an error, so its value did not change.', 'Tell whoever maintains this job.', NO_UNDEFINED);
        el.shadowRoot.append(refused);
        throw new TypeError(NO_UNDEFINED);
      }
      value = next;
      textarea.value = JSON.stringify(next, null, 2);
      el.buildUiChanged?.();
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
  const [res, text] = await request(url, `query ${id} failed`, { signal, headers: { Accept: 'application/json' } });
  // Jenkins answers some errors (403, 500, expired session) with HTML.
  const body = parseJson(text, undefined);
  if (!res.ok || body === undefined) throw failed(res.status, `query ${id} failed: HTTP ${res.status}`, body?.error);
  return body;
}

// Jenkins's .jenkins-input sets display, which beats the hidden attribute, so set both.
function showTextarea(textarea, shown) {
  textarea.hidden = !shown;
  textarea.style.display = shown ? '' : 'none';
}

function showError(el, textarea, error) {
  // A panel's textarea is read-only.
  const what = textarea.readOnly ? 'panel' : 'form';
  const why = helpful.get(error) ?? `The ${what} itself has an error. Reload the page once; if that does not help, tell whoever maintains this job.`;
  const now = textarea.readOnly ? 'Its data is shown below.' : 'You can still go on without the form: edit the value below, which is JSON.';
  const detail = [`${el.dataset.name}: ${error && error.message ? error.message : error}`, typeof error?.cause === 'string' ? error.cause : ''];
  el.shadowRoot.replaceChildren(errorBox(`This ${what} could not load.`, `${why} ${now}`, detail.filter(Boolean).join('\n')));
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

// Scrolls what `place` measures clear of Jenkins's sticky header and Build bar, and no further. Twice: while the form is
// below the window's edge, as on a phone, the bar sits lower than where it then sticks.
function scrollClear(place) {
  const bar = document.getElementById('bottom-sticker');
  for (let i = 0; i < 2; i++) {
    const { top, bottom } = place();
    const under = bar ? bottom + 16 - bar.getBoundingClientRect().top : 0;
    const header = document.querySelector('.jenkins-header')?.getBoundingClientRect().bottom ?? 0;
    const room = top - 16 - Math.max(header, 0);
    const by = under > 0 ? Math.min(under, Math.max(room, 0)) : Math.min(room, 0);
    if (by) scrollBy({ top: by, behavior: 'instant' });
  }
}

/** The form whose values /build-ui/check can check: Build with Parameters ({}), an input step ({ run, input }), or null. */
function checkable(form) {
  const path = new URL(form.getAttribute('action') || '', location.href).pathname;
  const input = /\/(\d+)\/input\/([^/]+)\/submit$/.exec(path);
  if (input) return { run: input[1], input: decodeURIComponent(input[2]) };
  return path.endsWith('/build') ? {} : null;
}

// What the controller has against the value of `el`, before the page goes away; [] whenever the check itself fails:
// the submit's own check decides.
async function check(el, value, where) {
  if (!el.dataset.job || value.length > MAX_VALUE) return [];
  try {
    const res = await fetch(`${contentURL}check`, {
      method: 'POST',
      headers: head.crumbHeader ? { [head.crumbHeader]: head.crumbValue } : {},
      body: new URLSearchParams({ ...where, job: el.dataset.job, parameter: el.dataset.name, value }),
      signal: AbortSignal.timeout(3000),
    });
    const { errors } = await res.json();
    return res.ok && Array.isArray(errors) ? errors.map(String) : [];
  } catch {
    return [];
  }
}

const valueField = (el) => el.parentElement.querySelector('textarea.build-ui-value');

// One listener per Jenkins form. Core's in-page Build dialog posts the form with fetch from a submit listener added before
// this one: the capture phase runs first on the form, and the other listeners must not run on a submit held here.
const guarded = new WeakSet();
function guardSubmit(form) {
  if (guarded.has(form)) return;
  guarded.add(form);
  let state = ''; // 'checking', 'going' while the checked submit runs, or 'gone' while the page waits for its answer
  let given = 0; // counts what makes a running check pointless: Abort, or the page left (it can come back from the browser's cache)
  addEventListener('pagehide', () => { given++; state = ''; });
  // The second click of a double click can come after the check, and a browser would send the form again: two builds.
  // Nothing tells a page that a submit failed or was a download, so Build comes back after 10 s.
  const gone = (e) => {
    state = 'gone';
    const at = ++given;
    const back = () => { if (at === given && state === 'gone') state = ''; };
    setTimeout(back, 10_000);
    // Cancelled by another script, which may ask first and submit later. Core's dialog cancels it to post with fetch.
    setTimeout(() => { if (e.defaultPrevented && !form.closest('dialog')) back(); });
  };
  let refused; // the values the last check refused
  form.addEventListener('submit', async (e) => {
    const { submitter } = e;
    // An input step's Abort sends no value.
    if (submitter?.name === 'abort') { given++; state = ''; return; }
    if (state === 'going') { gone(e); return; }
    const roots = [...form.querySelectorAll('.build-ui-root')];
    // Pressed while a form loads, it would send a value nobody has seen.
    const busy = roots.some((el) => el.ariaBusy);
    const where = checkable(form);
    const values = roots.map((el) => valueField(el).value);
    // Pressed again on the values the check refused: the submit's own check, which can know better, decides.
    if (!busy && !state && (!where || JSON.stringify(values) === refused)) { gone(e); return; }
    e.preventDefault();
    e.stopImmediatePropagation();
    if (busy || state) return;
    state = 'checking';
    const at = given;
    const answers = await Promise.all(roots.map((el, i) => check(el, values[i], where)));
    // A check that asks nothing answers while this submit event still runs, when requestSubmit does nothing.
    await new Promise((resolve) => setTimeout(resolve));
    // Core's dialog, closed meanwhile, has taken the form out of the page.
    if (at !== given || !form.isConnected) return;
    roots.forEach((el) => el.buildUiRefused?.remove());
    const boxes = answers.map((errors, i) => {
      if (!errors.length) return null;
      const box = errorBox('Jenkins would refuse this value, so it was not sent.', 'Correct it, then try again.');
      const list = document.createElement('ul');
      list.append(...errors.map((text) => Object.assign(document.createElement('li'), { textContent: text })));
      const said = box.firstChild;
      said.append(list);
      // Empty until the value changes: a screen reader announces a change of a live region it already knows.
      const old = document.createElement('div');
      old.setAttribute('role', 'status');
      box.append(old);
      box.tabIndex = -1;
      const el = roots[i];
      el.buildUiRefused = box;
      el.shadowRoot.append(box);
      // The reasons may no longer hold, but there can be several to correct, so they stay, marked as old.
      el.buildUiChanged = () => {
        if (!said.isConnected || valueField(el).value === values[i]) return;
        refused = undefined;
        said.remove();
        old.textContent = 'The value has changed since Jenkins checked it, and it is checked again when you send it. The reasons given before:';
        box.append(list);
      };
      return box;
    }).filter(Boolean);
    refused = boxes.length ? JSON.stringify(values) : undefined;
    // Changed while the check ran.
    roots.forEach((el) => el.buildUiChanged?.());
    if (boxes.length) {
      state = '';
      boxes[0].focus();
      scrollClear(() => boxes[0].getBoundingClientRect());
      return;
    }
    state = 'going';
    try { form.requestSubmit(submitter); } finally { if (state === 'going') state = ''; }
  }, true);
}

async function mountOne(el) {
  const textarea = valueField(el);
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
      try { if (el.isConnected && textarea.value.length <= MAX_VALUE) sessionStorage.setItem(key, textarea.value); } catch { /* no storage */ }
    });
  }
  if (textarea.form) guardSubmit(textarea.form);
  // Edited by hand, where the form could not load.
  textarea.addEventListener('input', () => el.buildUiChanged?.());
  // Characters typed in a field stay out of the page's shortcuts (design.md 2, rule 8).
  el.addEventListener('keydown', (e) => {
    const t = e.composedPath()[0];
    if (e.key?.length === 1 && t instanceof HTMLElement && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName))) e.stopPropagation();
  });
  // A field that takes keyboard focus scrolls clear of the sticky Build bar (design.md 2, rule 9).
  shadow.addEventListener('focusin', (e) => {
    const t = e.composedPath()[0];
    if (t.tagName === 'IFRAME' || !t.matches(':focus-visible')) return;
    scrollClear(() => t.getBoundingClientRect());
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
      const error = new Error(`This form's runtime ${runtimeId} needs eval, which this Jenkins's Content Security Policy blocks.`);
      helpful.set(error, 'This Jenkins does not let a form of this kind run. Tell whoever maintains this job.');
      throw error;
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
    if (signal.aborted) return;
    // The field is back, so the button to it goes, and focus with it.
    const focused = late && document.activeElement === late;
    late?.remove();
    showError(el, textarea, error);
    if (focused) textarea.focus();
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
  // The theme plugin's picker sets data-theme on <html>; its "system" theme follows the media query.
  const retheme = () => port.postMessage({ type: 'theme', theme: theme(el) });
  const themes = new MutationObserver(retheme);
  themes.observe(document.documentElement, { attributeFilter: ['data-theme'] });
  matchMedia('(prefers-color-scheme: dark)').addEventListener('change', retheme, { signal });
  signal.addEventListener('abort', () => themes.disconnect());
  signal.addEventListener('abort', () => { port.postMessage({ type: 'unmount' }); port.close(); });
  await new Promise((resolve, reject) => {
    const bootURL = `${rootURL}/build-ui-sandbox/boot.js`;
    let started = false;
    const timer = setTimeout(() => reject(new Error(started
      ? 'the sandboxed form did not finish starting within 30 s'
      : `the sandboxed form did not start within 30 s: ${bootURL} did not run`)), 30_000);
    const done = (fn, arg) => { clearTimeout(timer); fn(arg); };
    // The queries of the form that failed, by message: when one of them ends the form, the page can say why itself.
    const queries = new Map();
    port.onmessage = ({ data }) => {
      if (signal.aborted || !data) return;
      if (data.type === 'mounted') done(resolve);
      else if (data.type === 'started') started = true;
      // The frame's text goes only into the closed details: its code must not speak for Jenkins outside the frame.
      else if (data.type === 'error') done(reject, queries.get(data.message) || new Error(String(data.message)));
      else if (data.type === 'focus') revealInFrame(el, frame, data);
      else if (data.type === 'setValue' && typeof data.json === 'string') {
        try { textarea.value = JSON.stringify(JSON.parse(data.json), null, 2); } catch { /* not JSON: keep the last value */ }
        el.buildUiChanged?.();
      } else if (data.type === 'height' && Number.isFinite(data.height)) {
        frame.style.height = `${Math.min(Math.max(Math.ceil(data.height), 0), 10_000)}px`;
      } else if (data.type === 'query' && typeof data.provider === 'string') {
        query(data.provider, data.args ?? {}, signal).then(
          (body) => port.postMessage({ type: 'answer', id: data.id, ok: true, body }),
          (e) => {
            if (signal.aborted) return;
            queries.set(e.message, e);
            port.postMessage({ type: 'answer', id: data.id, ok: false, error: e.message, cause: e.cause });
          });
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
      // The boot script ran before this event, or it never will. Its requests carry no session, so a login proxy can refuse
      // what this page itself loads: ask the same way, and name the URL now instead of after 30 s.
      setTimeout(async () => {
        if (started || signal.aborted) return;
        try {
          const res = await fetch(bootURL, { credentials: 'omit', cache: 'no-store', signal });
          if (res.ok && !res.redirected) return;
          throw new Error(res.redirected ? `redirected to ${res.url}` : `HTTP ${res.status}`);
        } catch (e) {
          if (started) return;
          const error = new Error(`could not load ${bootURL}: ${e.message}`, { cause: 'The sandbox loads /build-ui-sandbox/ without a session, so a proxy in front of Jenkins must let it through.' });
          helpful.set(error, 'A part of the form did not arrive. Reload the page once; if that does not help, tell a Jenkins administrator.');
          done(reject, error);
        }
      }, 2000);
    }, { once: true });
    // After the loading line, which stays until the form in the frame has mounted.
    el.shadowRoot.append(frame);
  });
}

// A field in the frame took keyboard focus, `top` to `bottom` in the frame: scroll it clear of the sticky Build bar, as a
// field on the page. The frame's code is not trusted, so this moves the page only to a place inside the frame and only while
// the frame holds focus, and it never moves focus. Browsers let a frame do more by itself (design.md 13, mechanism 9).
function revealInFrame(el, frame, { top, bottom }, late = false) {
  if (el.shadowRoot.activeElement !== frame) {
    // The frame runs in its own process: its message can arrive some ms before this page learns that the frame has focus.
    if (!late) setTimeout(() => revealInFrame(el, frame, { top, bottom }, true), 50);
    return;
  }
  const box = frame.getBoundingClientRect();
  if (![top, bottom].every(Number.isFinite) || top < 0 || top > bottom || bottom > box.height) return;
  scrollClear(() => {
    const y = frame.getBoundingClientRect().top;
    return { top: y + top, bottom: y + bottom };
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

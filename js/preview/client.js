// The preview's own page script, outside every form: it shows each parameter's
// value and the controller's verdict on it, says what JSON dropped from a value
// passed to ui.setValue, lists CSP violations, and reloads the page when the
// server reports a changed file. It also switches Jenkins's dark theme on and
// off. host.js writes the value into the textarea without an event, so this
// polls the textarea.

// data-theme on <html>, as Jenkins's Dark Theme plugin has it. The page starts as the system is set and then
// remembers the choice.
const dark = document.querySelector('.preview-theme input');
let chosen = null;
try { chosen = localStorage.getItem('theme'); } catch { /* storage is blocked: nothing is remembered */ }
dark.checked = chosen ? chosen === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches;
const applyTheme = () => { document.documentElement.dataset.theme = dark.checked ? 'dark' : 'light'; };
applyTheme();
dark.addEventListener('change', () => {
  try { localStorage.setItem('theme', dark.checked ? 'dark' : 'light'); } catch { /* not remembered */ }
  applyTheme();
  // host.js copies the theme into a sandboxed form's frame when it loads, and not again.
  if (document.querySelector('.build-ui-root[data-sandbox="true"]')) location.reload();
});

const cspList = document.querySelector('.preview-csp ul');
document.addEventListener('securitypolicyviolation', (e) => {
  const item = document.createElement('li');
  item.textContent = `${e.effectiveDirective} blocked ${e.blockedURI || 'inline code'}${e.sourceFile ? ` in ${e.sourceFile}:${e.lineNumber}` : ''}`;
  cspList.append(item);
  cspList.parentElement.hidden = false;
});

// host.js keeps `ui` to itself: ui.setValue(next) runs `textarea.value = JSON.stringify(next, null, 2)`.
// To see `next`, this script (it runs before host.js) remembers the argument of such a stringify call, and
// each textarea's value setter below claims it in the same turn. A sandboxed form sends JSON across its
// frame's port, so its `next` never reaches this page.
const stringify = JSON.stringify;
const textareaValue = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value');
let lastStringify = null;
JSON.stringify = function (value, replacer, space) {
  const text = stringify.apply(this, arguments);
  lastStringify = replacer === null && space === 2 ? { value, text } : null;
  return text;
};

// host.js catches what a form throws while it loads, shows the message in the form and hands the Error to
// console.error only. Its stack has the module's line and column; the server turns them into the line of the file.
const consoleError = console.error;
const formErrors = new Map(); // parameter name -> what to do with its error
console.error = function (...args) {
  consoleError.apply(this, args);
  if (args[0] === '[build-ui]') formErrors.get(args[1])?.(args[2]);
};

/** What JSON drops or changes in a value passed to ui.setValue, one line each; [] when JSON holds all of it. */
function jsonLosses(x, at = '', inList = false) {
  const say = (what, kept) => [`setValue got ${what}${at && ` at ${at}`}; JSON ${kept}`];
  if (x === undefined || typeof x === 'function' || typeof x === 'symbol') {
    return say(x === undefined ? 'undefined' : `a ${typeof x}`, at === '' ? 'keeps nothing' : inList ? 'keeps null' : 'drops the property');
  }
  if (typeof x === 'number' && !Number.isFinite(x)) return say(String(x), 'keeps null');
  if (x === null || typeof x !== 'object') return [];
  const type = [Set, Map, Date].find((t) => x instanceof t);
  if (type) return say(`a ${type.name}`, `keeps ${stringify(x)}`);
  if (typeof x.toJSON === 'function') return [];
  return Object.entries(x).flatMap(([key, v]) => jsonLosses(v, `${at}/${key}`, Array.isArray(x)));
}

function follow(form) {
  const textarea = form.querySelector('textarea.build-ui-value');
  const name = form.querySelector('input[name="name"]').value;
  const panel = document.querySelector(`.preview-value[data-for="${CSS.escape(name)}"]`);
  const pre = panel.querySelector('.preview-json');
  const lost = panel.querySelector('.preview-lost');
  const verdict = panel.querySelector('.preview-verdict');
  const list = panel.querySelector('.preview-errors');
  const items = (lines) => lines.map((message) => Object.assign(document.createElement('li'), { textContent: message }));
  Object.defineProperty(textarea, 'value', {
    configurable: true,
    get: () => textareaValue.get.call(textarea),
    set(text) {
      textareaValue.set.call(textarea, text);
      const lines = lastStringify && lastStringify.text === text ? jsonLosses(lastStringify.value) : [];
      lastStringify = null;
      lost.replaceChildren(...items(lines.length > 5 ? [...lines.slice(0, 5), `and ${lines.length - 5} more`] : lines));
    },
  });
  formErrors.set(name, async (error) => {
    const key = form.querySelector('.build-ui-root')?.dataset.module;
    const [, line, column] = (key && new RegExp(`/build-ui/${key}:(\\d+):(\\d+)`).exec(error?.stack)) || [];
    const res = await fetch('/_preview/form-error', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: stringify({ name, message: error?.message ?? String(error), line: Number(line), column: Number(column) }),
    });
    const { at } = await res.json();
    if (at) panel.querySelector('.preview-thrown').textContent = `The form threw this error at ${at}.`;
  });
  let shown = null;
  let asked = 0;
  async function update() {
    const text = textarea.value;
    if (text === shown) return;
    shown = text;
    pre.textContent = text;
    const ticket = ++asked;
    const res = await fetch('/_preview/validate', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: stringify({ name, value: text }),
    });
    const { errors = [], notes = [], error } = await res.json();
    if (ticket !== asked) return; // a newer value is on its way
    const all = error ? [error] : errors;
    // A value whose Git refs nothing here could check is neither accepted nor refused: the verdict says which part waits for Jenkins.
    const unchecked = all.length === 0 && notes.length > 0;
    panel.dataset.valid = unchecked ? 'unchecked' : String(all.length === 0);
    verdict.textContent = all.length > 0 ? 'The controller would refuse this value:'
      : unchecked ? 'The controller would accept this value if its Git refs exist:' : 'The controller would accept this value.';
    list.replaceChildren(...items(unchecked ? notes : all));
  }
  // Typed into the JSON field by hand: the text is the value, and nothing was lost on the way.
  textarea.addEventListener('input', () => { lost.replaceChildren(); update(); });
  setInterval(update, 200);
  update();
}

for (const form of document.querySelectorAll('.build-ui')) follow(form);

new EventSource('/_preview/events').addEventListener('message', (e) => {
  if (e.data === 'reload') location.reload();
});

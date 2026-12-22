// Runtime "schema-form": the declarative tier. It needs no job module; it draws
// the form from the parameter's JSON Schema and implements mount() itself.
//
// Widgets: enum or oneOf -> select, boolean -> checkbox, number/integer -> number
// input, string -> text input (x-widget: "textarea" for multi-line), array of enum
// or oneOf -> checkbox group, object -> fieldset, x-enum-from or x-git-ref ->
// select filled by ui.query, with a text input as the way out. A property with
// "x-show-if": { "otherField": true } (or a list of allowed values) is shown only
// while its sibling matches, and its value is dropped while hidden. On a choice of
// oneOf the same keyword offers the choice only then. The controller reads the
// keyword the same way (allowedChoices and holds are the preview's port of it).
// A value that another field's change made wrong is taken out and a line under
// the field says so; the form never picks a replacement. That goes for a choice
// that is no longer offered, and for a value whose x-enum-from arguments changed:
// nobody checks that one later, so it must not outlive the answer it came from.
// The value submitted is the value shown, from the first render on: a missing
// boolean is an unchecked box, so it becomes false, and hidden properties in the
// initial value are dropped too.
// A property in its object's "required" list says "(required)" after its label,
// and its input carries required and aria-required; a group (checkbox group,
// object) says it in its legend only, because aria-required is not allowed on a
// fieldset. A boolean is never marked: its box always sends true or false.
// A required text field the person cleared sends no key, as one they never
// typed in does, so the controller refuses it as missing. A default of "" is
// sent as it is until the person types. An optional nested object that a
// change leaves empty sends no key either, as before anything was typed in it.
// required changes what is shown and announced, not what can be sent: the
// inputs live in a shadow root, outside the build form, and the controller
// checks the value.
import { h, render } from 'preact';
import { useEffect, useId, useLayoutEffect, useRef, useState } from 'preact/hooks';
import htm from 'htm';
import { allowedChoices, equal, holds } from '../preview/schema.mjs';

const html = htm.bind(h);

const text = (value) => (typeof value === 'string' ? value : JSON.stringify(value));
const titleOf = (properties, name) => properties[name]?.title || name;
const labelled = ({ const: value, title }) => ({ value, label: title || text(value) });

// Every choice a schema lists, or undefined when it lists none; with siblings, only those allowed next to them.
function choicesOf(schema, siblings) {
  if (schema?.oneOf) return (siblings ? allowedChoices(schema.oneOf, siblings) : schema.oneOf).map(labelled);
  return schema?.enum?.map((value) => ({ value, label: text(value) }));
}

// Where a field's choices come from: its x-enum-from, or gitRefs for a string whose x-git-ref the controller checks.
function sourceOf(schema) {
  if (schema['x-enum-from']) return schema['x-enum-from'];
  const kind = schema['x-git-ref'];
  if (!kind || schema.type !== 'string' || choicesOf(schema)) return undefined;
  const repository = schema['x-git-repository'];
  // Newest version first for tags; 1000 is the most gitRefs lists.
  return { query: 'gitRefs', refs: kind === 'branch' ? ['branches'] : kind === 'tag' ? ['tags'] : ['branches', 'tags'],
    args: { limit: 1000, ...(kind === 'tag' && { sort: 'version-desc' }), ...(repository && { repository }) } };
}

// The names in the {placeholders} of a source's arguments.
const dependsOn = (source) => Object.values(source?.args ?? {})
  .flatMap((arg) => (typeof arg === 'string' ? [...arg.matchAll(/\{([^{}]*)\}/g)].map((m) => m[1]) : []));

// The object as the form shows it: missing booleans false, hidden properties and
// values that are not a choice (any more) dropped, nested objects that exist
// settled the same way. notes gets a sentence per field that lost a value.
function settle(schema, value, notes = {}) {
  const out = { ...value };
  const entries = Object.entries(schema.properties || {});
  for (const [k, s] of entries) if (s.type === 'boolean' && !s.oneOf && (!s.enum || s.enum.includes(false)) && out[k] === undefined) out[k] = false;
  // Dropping a value can hide a field or a choice further up, so until nothing changes.
  for (let again = true; again;) {
    again = false;
    for (const [k, s] of entries) {
      if (!Object.hasOwn(out, k)) continue;
      const lost = [];
      const offered = (choices, v) => choices.some((c) => equal(c.value, v)) || (lost.push(v), false);
      const list = Array.isArray(out[k]) && choicesOf(s.items, out);
      const choices = choicesOf(s, out);
      if (!holds(s['x-show-if'], out)) delete out[k];
      else if (choices && !offered(choices, out[k])) delete out[k];
      else if (list) out[k] = out[k].filter((v) => offered(list, v));
      else {
        if (s.type === 'object' && out[k] && typeof out[k] === 'object') out[k] = settle(s, out[k]);
        continue;
      }
      again ||= !Object.hasOwn(out, k) || lost.length > 0;
      if (lost.length) {
        const all = choicesOf(list ? s.items : s);
        const names = lost.map((v) => `\u201c${all.find((c) => equal(c.value, v))?.label ?? text(v)}\u201d`).join(', ');
        notes[k] = lost.length > 1 ? `${names} are not among these choices, so they were cleared.` : `${names} is not one of these choices, so it was cleared.`;
      }
    }
  }
  return out;
}

// Keeps the text being typed ("0.0" on the way to "0.05") while it still means the
// current value; Number("0.0") is 0, and writing 0 back would erase the ".0".
function NumberInput({ id, schema, value, onChange, need, control }) {
  const [text, setText] = useState(value ?? '');
  const shown = text !== '' && Number(text) === value ? text : (value ?? '');
  return html`<input id=${id} ref=${control} type="number" step=${schema.type === 'integer' ? 1 : 'any'} value=${shown} ...${need}
    onInput=${(e) => { const t = e.currentTarget.value; setText(t); onChange(t === '' ? undefined : Number(t)); }} />`;
}

// A select over { value, label } choices. unset is what it says while there is no value; a value that is not
// among the choices stays, marked with `missing`, so the select never shows one value and sends another.
function Select({ id, control, choices, value, onChange, unset, missing = '', need, busy }) {
  const own = useRef();
  const select = control ?? own;
  const wasUnset = useRef(false);
  wasUnset.current ||= value === undefined;
  // Once there, the empty option stays, so the options do not move under the person and a field can go back to none.
  const first = wasUnset.current ? 1 : 0;
  const all = value === undefined || choices.some((c) => equal(c.value, value)) ? choices : [{ value, label: text(value) + missing }, ...choices];
  const index = value === undefined ? 0 : first + all.findIndex((c) => equal(c.value, value));
  // New options leave the browser's own idea of what is selected. Write it only when it differs.
  useLayoutEffect(() => { if (select.current.selectedIndex !== index) select.current.selectedIndex = index; });
  return html`<select id=${id} ref=${select} ...${need} aria-busy=${busy ? 'true' : undefined}
    onChange=${(e) => onChange(all[e.currentTarget.selectedIndex - first]?.value)}>
    ${first === 1 && html`<option value="">${unset}</option>`}
    ${all.map((c) => html`<option value=${text(c.value)}>${c.label}</option>`)}
  </select>`;
}

const emptyText = (required) => (required ? 'Choose\u2026' : '(none)');

// What a list of choices says when none is allowed: which field to fill in first, if one is empty.
function nothingYet(oneOf = [], siblings, properties) {
  const first = oneOf.flatMap((c) => Object.keys(c['x-show-if'] ?? {})).find((name) => siblings[name] === undefined);
  return first ? `Choose ${titleOf(properties, first)} first` : 'Nothing to choose';
}

const at = (doc, pointer = '') => pointer.split('/').slice(1)
  .reduce((node, key) => node?.[key.replaceAll('~1', '/').replaceAll('~0', '~')], doc);

// Two repositories, or a branch and a tag, can list one value twice.
function once(choices) {
  const seen = new Set();
  return choices.filter((c) => !seen.has(c.value) && seen.add(c.value));
}

// The choices in an answer, or an Error that tells the author what the answer lacks.
function readChoices(source, schema, answer) {
  if (source.refs) {
    const choices = source.refs.flatMap((list) => (answer[list] ?? []).map(({ name }) =>
      ({ value: name, label: list === 'tags' && source.refs.length > 1 ? `${name} (tag)` : name })));
    const total = source.refs.reduce((sum, list) => sum + (answer.total?.[list] ?? 0), 0);
    return { choices: once(choices), cut: total > choices.length && `The list shows ${choices.length} of ${total}.` };
  }
  const list = at(answer, source.items);
  if (!Array.isArray(list) && Array.isArray(answer)) throw new Error(`the answer of ${source.query} is the list itself, so leave "items" out of x-enum-from`);
  if (!Array.isArray(list)) throw new Error(`the answer of ${source.query} has no list at "${source.items ?? ''}"`);
  const choices = [];
  for (const entry of list) {
    const found = at(entry, source.value);
    // Number('') is 0 and Number(true) is 1, which the answer does not say.
    const value = schema.type === 'string' ? found : typeof found === 'string' && found.trim() ? Number(found) : found;
    if (schema.type === 'string' ? !['string', 'number', 'boolean'].includes(typeof found) : !(schema.type === 'integer' ? Number.isInteger : Number.isFinite)(value)) {
      throw new Error(`an entry in the answer of ${source.query} has no ${schema.type} at "${source.value ?? ''}"`);
    }
    const label = at(entry, source.label ?? source.value);
    choices.push({ value: schema.type === 'string' ? String(value) : value, label: String(label ?? found) });
  }
  // gitRefs counts each of its lists under "total", by the same name; a limit that was reached is only a guess.
  const total = at(answer.total, source.items);
  return { choices: once(choices), cut: typeof total === 'number' ? total > list.length && `The list shows ${list.length} of ${total}.`
    : list.length >= Number(source.args?.limit) && `The list shows the first ${list.length}.` };
}

// A field whose choices come from ui.query. The controller does not check the value against them (x-git-ref is
// its own check), and a list can be cut, empty or fail, so a value can always be typed.
function QueryField({ ui, id, schema, source, value, onChange, required, need, siblings, properties, label }) {
  const [state, setState] = useState({});
  const [typing, setTyping] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [filter, setFilter] = useState('');
  const control = useRef();
  const refocus = useRef(false);
  const asked = useRef(false);
  const waitFor = dependsOn(source).find((name) => ['', null, undefined].includes(siblings[name]));
  const args = Object.fromEntries(Object.entries(source.args ?? {}).map(([name, arg]) =>
    [name, typeof arg === 'string' ? arg.replace(/\{([^{}]*)\}/g, (_, key) => String(siblings[key])) : arg]));
  if (['gitRefs', 'jenkinsRuns'].includes(source.query)) args.job ??= ui.job;
  const question = waitFor ? null : JSON.stringify([source.query, args, attempt]);
  useEffect(() => {
    if (question === null) return undefined;
    const abort = new AbortController();
    const settled = (next) => { if (!abort.signal.aborted) setState({ question, ...next }); };
    // The first question goes out at once; later ones wait for the typing in another field to pause.
    const timer = setTimeout(async () => {
      try {
        settled(readChoices(source, schema, await ui.query(source.query, args, { signal: abort.signal })));
      } catch (e) {
        settled({ error: e.message });
      }
    }, asked.current ? 300 : 0);
    asked.current = true;
    return () => { clearTimeout(timer); abort.abort(); };
  }, [question]);

  const loading = question !== null && state.question !== question;
  const { choices = [], error, cut } = loading || waitFor ? {} : state;
  const empty = !loading && !waitFor && !error && choices.length === 0;
  const manual = typing || !!error || empty;
  // A button that swapped the control takes the focus with it, unless the person has moved on.
  useLayoutEffect(() => {
    if (!refocus.current) return;
    if (refocus.current === 'now' || document.activeElement === document.body) control.current.focus();
    refocus.current = loading ? 'if lost' : false;
  }, [manual, loading, typing]);
  const swap = (next) => { refocus.current = 'now'; next(); };

  const filtered = choices.length > 20;
  const wanted = filtered ? filter.trim().toLowerCase() : '';
  const shown = wanted ? choices.filter((c) => c.label.toLowerCase().includes(wanted) || equal(c.value, value)) : choices;
  const status = loading ? 'Loading the choices\u2026'
    : error ? `The choices could not be loaded, so type a value. Reason: ${error}`
    : empty ? 'The list is empty, so type a value.'
    : cut && !typing ? `${cut} Type a value that is not in it.`
    : wanted && !typing ? `${shown.length} of ${choices.length} match the filter.` : '';
  const described = { ...need, 'aria-describedby': `${id}-status ${need['aria-describedby']}` };
  const field = manual
    ? schema.type === 'string'
      ? html`<input id=${id} ref=${control} ...${described} value=${value ?? ''} spellcheck=${false}
          onInput=${(e) => onChange(e.currentTarget.value || undefined)} />`
      : html`<${NumberInput} id=${id} control=${control} schema=${schema} value=${value} onChange=${onChange} need=${described} />`
    : html`<${Select} id=${id} control=${control} choices=${shown} value=${value} onChange=${onChange} need=${described}
        busy=${loading} missing=${loading || waitFor ? '' : ' (not in the list)'}
        unset=${waitFor ? `Choose ${titleOf(properties, waitFor)} first` : loading ? 'Loading\u2026' : emptyText(required)} />`;
  return html`${!manual && filtered && html`<input type="search" aria-label=${`Filter ${label}`} placeholder="Filter"
      value=${filter} onInput=${(e) => setFilter(e.currentTarget.value)} />`}
    ${field}
    <small id=${`${id}-status`} class="help" role="status">${status}</small>
    <span>
      ${error && html`<button type="button" aria-label=${`Try again to load ${label}`} onClick=${() => swap(() => setAttempt(attempt + 1))}>Try again</button>`}
      ${!error && !empty && !waitFor && html`<button type="button" aria-label=${typing ? `Choose from the list for ${label}` : `Type a value for ${label}`}
        onClick=${() => swap(() => setTyping(!typing))}>${typing ? 'Choose from the list' : 'Type a value'}</button>`}
    </span>`;
}

function Field({ ui, name, schema, value, onChange, required, siblings, properties, note }) {
  // The input's own aria-required says "required" to a screen reader, so the label's word is for the eye only.
  const label = [schema.title || name, required && html`<span aria-hidden="true"> (required)</span>`];
  const legend = [schema.title || name, required && ' (required)'];
  // Unique per field: nested objects may repeat a key, and a label must name its own input.
  const id = useId();
  const source = sourceOf(schema);
  const choices = choicesOf(schema, siblings);
  const items = schema.type === 'array' && choicesOf(schema.items, siblings);
  // A live region has to be there before its text, so every field that can lose a value has one.
  const said = html`<small id=${`${id}-note`} class="help" role="status">${note}</small>`;
  const clears = source || choices || items;
  const help = [clears && said, schema.description && html`<small id=${`${id}-help`} class="help">${schema.description}</small>`];
  const describe = [clears && `${id}-note`, schema.description && `${id}-help`].filter(Boolean).join(' ') || undefined;
  const need = { 'aria-describedby': describe, ...(required && { required: true, 'aria-required': 'true' }) };
  if (source) {
    return html`<label for=${id}>${label}</label>
      <${QueryField} ui=${ui} id=${id} schema=${schema} source=${source} value=${value} onChange=${onChange} required=${required} need=${need}
        siblings=${siblings} properties=${properties} label=${schema.title || name} />${help}`;
  }
  if (choices) {
    return html`<label for=${id}>${label}</label>
      <${Select} id=${id} choices=${choices} value=${value} onChange=${onChange} need=${need}
        unset=${choices.length ? emptyText(required) : nothingYet(schema.oneOf, siblings, properties)} />${help}`;
  }
  if (schema.type === 'boolean') {
    return html`<label><input id=${id} type="checkbox" aria-describedby=${describe} checked=${!!value}
      onChange=${(e) => onChange(e.currentTarget.checked)} /> ${schema.title || name}</label>${help}`;
  }
  if (schema.type === 'number' || schema.type === 'integer') {
    return html`<label for=${id}>${label}</label>
      <${NumberInput} id=${id} schema=${schema} value=${value} onChange=${onChange} need=${need} />${help}`;
  }
  if (items) {
    const selected = Array.isArray(value) ? value : [];
    const has = (list, c) => list.some((v) => equal(v, c.value));
    return html`<fieldset id=${id} aria-describedby=${describe}><legend>${legend}</legend>
      ${items.map((c) => html`<label class="choice" key=${text(c.value)}><input type="checkbox" value=${text(c.value)} checked=${has(selected, c)}
        onChange=${(e) => onChange(items.filter((o) => (o === c ? e.currentTarget.checked : has(selected, o))).map((o) => o.value))} /> ${c.label}</label>`)}
      ${items.length === 0 && html`<span>${nothingYet(schema.items.oneOf, siblings, properties)}</span>`}
      ${help}</fieldset>`;
  }
  if (schema.type === 'object') {
    return html`<fieldset id=${id} aria-describedby=${describe}><legend>${legend}</legend>
      <${ObjectFields} ui=${ui} schema=${schema} value=${value || {}}
        onChange=${(next) => onChange(!required && Object.keys(next).length === 0 ? undefined : next)} />${help}</fieldset>`;
  }
  const Tag = schema['x-widget'] === 'textarea' ? 'textarea' : 'input';
  // A required text field the person cleared sends no key, as it did before they typed,
  // so "required" refuses it in both cases instead of accepting "".
  return html`<label for=${id}>${label}</label>
    <${Tag} id=${id} ...${need} value=${value ?? ''}
      onInput=${(e) => { const t = e.currentTarget.value; onChange(t === '' && required ? undefined : t); }} />${help}`;
}

function ObjectFields({ ui, schema, value: given, onChange }) {
  const properties = schema.properties || {};
  const entries = Object.entries(properties);
  const [notes, setNotes] = useState(() => { const first = {}; settle(schema, given, first); return first; });
  const value = settle(schema, given);
  const update = (key, next) => {
    // A note stays until its own field changes: the person may be looking elsewhere when it appears.
    const said = { ...notes, [key]: undefined };
    let copy = { ...value, [key]: next };
    if (next === undefined) delete copy[key];
    for (let again = true; again;) {
      again = false;
      copy = settle(schema, copy, said);
      for (const [k, s] of entries) {
        const cause = k !== key && copy[k] !== undefined && dependsOn(s['x-enum-from']).find((name) => !equal(copy[name], value[name]));
        if (cause) {
          said[k] = `\u201c${text(copy[k])}\u201d was cleared because ${titleOf(properties, cause)} changed.`;
          delete copy[k];
          again = true;
        }
      }
    }
    for (const [k, s] of entries) if (!holds(s['x-show-if'], copy)) delete said[k];
    setNotes(said);
    onChange(copy);
  };
  return entries
    .filter(([, s]) => holds(s['x-show-if'], value))
    .map(([key, s]) => html`<div class="field" key=${key}>
      <${Field} ui=${ui} name=${key} schema=${s} value=${s.type === 'object' ? given?.[key] : value[key]}
        required=${Array.isArray(schema.required) && schema.required.includes(key)} siblings=${value} properties=${properties}
        note=${notes[key]} onChange=${(next) => update(key, next)} /></div>`);
}

function Form({ ui, given }) {
  const [value, setValue] = useState(given);
  const change = (next) => { setValue(next); ui.setValue(next); };
  return html`<div class="schema-form">
    <${ObjectFields} ui=${ui} schema=${ui.schema} value=${value} onChange=${change} /></div>`;
}

const sheet = new CSSStyleSheet();
sheet.replaceSync(`
  /* minmax(0, 1fr): a select is as wide as its longest option, and must not push the form out of a phone's screen. */
  .schema-form { display: grid; grid-template-columns: minmax(0, 1fr); gap: .75rem; max-width: 40rem; overflow-wrap: anywhere; }
  .field, fieldset { display: grid; grid-template-columns: minmax(0, 1fr); gap: .25rem; }
  .choice { display: flex; align-items: center; }
  /* Out of the grid, so it leaves no gap, and not display: none, which would keep a live region from speaking. */
  [role=status]:empty { position: absolute; }
  /* Jenkins 2.541 --text-color-secondary is under 4.5:1 on its background; see host.js. */
  .help { color: color-mix(in oklch, var(--text-color-secondary, #666) 60%, var(--text-color, #000)); }
`);

export function mount({ root, ui }) {
  if (!ui.schema || ui.schema.type !== 'object') {
    throw new Error('schema-form needs a schema whose type is "object"');
  }
  const shadow = root.getRootNode();
  if (shadow instanceof ShadowRoot) shadow.adoptedStyleSheets = [...shadow.adoptedStyleSheets, sheet];
  // As it came, so that the form can say what it had to leave out; ui.value changes with setValue.
  const given = ui.value;
  const initial = settle(ui.schema, given);
  if (JSON.stringify(initial) !== JSON.stringify(given)) ui.setValue(initial);
  render(html`<${Form} ui=${ui} given=${given} />`, root);
  return () => render(null, root);
}

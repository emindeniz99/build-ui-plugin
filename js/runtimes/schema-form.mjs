// Runtime "schema-form": the declarative tier. It needs no job module; it draws
// the form from the parameter's JSON Schema and implements mount() itself.
//
// Widgets: enum -> select, boolean -> checkbox, number/integer -> number input,
// string -> text input (x-widget: "textarea" for multi-line), array of enum ->
// checkbox group, object -> fieldset. A property with
// "x-show-if": { "otherField": true } (or a list of allowed values) is shown only
// while its sibling matches, and its value is dropped while hidden.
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
import { useId, useState } from 'preact/hooks';
import htm from 'htm';

const html = htm.bind(h);

function visible(schema, siblings) {
  const rule = schema['x-show-if'];
  if (!rule) return true;
  return Object.entries(rule).every(([key, want]) =>
    Array.isArray(want) ? want.includes(siblings?.[key]) : siblings?.[key] === want);
}

// The object as the form shows it: missing booleans false, hidden properties
// dropped, nested objects that exist settled the same way.
function settle(schema, value) {
  const out = { ...value };
  const entries = Object.entries(schema.properties || {});
  for (const [k, s] of entries) if (s.type === 'boolean' && out[k] === undefined) out[k] = false;
  for (const [k, s] of entries) {
    if (!visible(s, out)) delete out[k];
    else if (s.type === 'object' && out[k] && typeof out[k] === 'object') out[k] = settle(s, out[k]);
  }
  return out;
}

// Keeps the text being typed ("0.0" on the way to "0.05") while it still means the
// current value; Number("0.0") is 0, and writing 0 back would erase the ".0".
function NumberInput({ id, schema, value, onChange, need }) {
  const [text, setText] = useState(value ?? '');
  const shown = text !== '' && Number(text) === value ? text : (value ?? '');
  return html`<input id=${id} type="number" step=${schema.type === 'integer' ? 1 : 'any'} value=${shown} ...${need}
    onInput=${(e) => { const t = e.currentTarget.value; setText(t); onChange(t === '' ? undefined : Number(t)); }} />`;
}

function Field({ name, schema, value, onChange, required }) {
  // The input's own aria-required says "required" to a screen reader, so the label's word is for the eye only.
  const label = [schema.title || name, required && html`<span aria-hidden="true"> (required)</span>`];
  const legend = [schema.title || name, required && ' (required)'];
  const need = required ? { required: true, 'aria-required': 'true' } : {};
  const help = schema.description && html`<small class="help">${schema.description}</small>`;
  // Unique per field: nested objects may repeat a key, and a label must name its own input.
  const id = useId();
  if (schema.enum) {
    return html`<label for=${id}>${label}</label>
      <select id=${id} ...${need} value=${value ?? ''} onChange=${(e) => onChange(schema.enum[e.currentTarget.selectedIndex])}>
        ${schema.enum.map((option) => html`<option value=${String(option)}>${String(option)}</option>`)}
      </select>${help}`;
  }
  if (schema.type === 'boolean') {
    return html`<label><input id=${id} type="checkbox" checked=${!!value}
      onChange=${(e) => onChange(e.currentTarget.checked)} /> ${schema.title || name}</label>${help}`;
  }
  if (schema.type === 'number' || schema.type === 'integer') {
    return html`<label for=${id}>${label}</label>
      <${NumberInput} id=${id} schema=${schema} value=${value} onChange=${onChange} need=${need} />${help}`;
  }
  if (schema.type === 'array' && schema.items?.enum) {
    const selected = Array.isArray(value) ? value : [];
    return html`<fieldset id=${id}><legend>${legend}</legend>
      ${schema.items.enum.map((option) => html`<label class="choice"><input type="checkbox" value=${String(option)}
        checked=${selected.includes(option)}
        onChange=${(e) => onChange(e.currentTarget.checked
          ? schema.items.enum.filter((o) => o === option || selected.includes(o))
          : selected.filter((o) => o !== option))} /> ${String(option)}</label>`)}
      ${help}</fieldset>`;
  }
  if (schema.type === 'object') {
    return html`<fieldset id=${id}><legend>${legend}</legend>
      <${ObjectFields} schema=${schema} value=${value || {}}
        onChange=${(next) => onChange(!required && Object.keys(next).length === 0 ? undefined : next)} />${help}</fieldset>`;
  }
  const Tag = schema['x-widget'] === 'textarea' ? 'textarea' : 'input';
  // A required text field the person cleared sends no key, as it did before they typed,
  // so "required" refuses it in both cases instead of accepting "".
  return html`<label for=${id}>${label}</label>
    <${Tag} id=${id} ...${need} value=${value ?? ''}
      onInput=${(e) => { const t = e.currentTarget.value; onChange(t === '' && required ? undefined : t); }} />${help}`;
}

function ObjectFields({ schema, value: given, onChange }) {
  const value = settle(schema, given);
  const update = (key, next) => {
    const copy = { ...value, [key]: next };
    if (next === undefined) delete copy[key];
    onChange(settle(schema, copy));
  };
  return Object.entries(schema.properties || {})
    .filter(([, s]) => visible(s, value))
    .map(([key, s]) => html`<div class="field" key=${key}>
      <${Field} name=${key} schema=${s} value=${value[key]} required=${Array.isArray(schema.required) && schema.required.includes(key)}
        onChange=${(next) => update(key, next)} /></div>`);
}

function Form({ ui }) {
  const [value, setValue] = useState(ui.value);
  const change = (next) => { setValue(next); ui.setValue(next); };
  return html`<div class="schema-form">
    <${ObjectFields} schema=${ui.schema} value=${value} onChange=${change} /></div>`;
}

const sheet = new CSSStyleSheet();
sheet.replaceSync(`
  .schema-form { display: grid; gap: .75rem; max-width: 40rem; }
  .field { display: grid; gap: .25rem; }
  fieldset { display: grid; gap: .25rem; }
  .choice { display: flex; align-items: center; }
  /* Jenkins 2.541 --text-color-secondary is under 4.5:1 on its background; see host.js. */
  .help { color: color-mix(in oklch, var(--text-color-secondary, #666) 60%, var(--text-color, #000)); }
`);

export function mount({ root, ui }) {
  if (!ui.schema || ui.schema.type !== 'object') {
    throw new Error('schema-form needs a schema whose type is "object"');
  }
  const shadow = root.getRootNode();
  if (shadow instanceof ShadowRoot) shadow.adoptedStyleSheets = [...shadow.adoptedStyleSheets, sheet];
  const initial = settle(ui.schema, ui.value);
  if (JSON.stringify(initial) !== JSON.stringify(ui.value)) ui.setValue(initial);
  render(html`<${Form} ui=${ui} />`, root);
  return () => render(null, root);
}

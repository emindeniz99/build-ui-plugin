// @ts-check
/// <reference path="./example-providers.d.ts" />
// A form that reads another plugin's provider, typed through example-providers.d.ts.

/** @type {import('../../types/build-ui').MountFor<'none'>} */
export default async function mount({ root, ui, signal }) {
  const last = await ui.query('lastSuccess', { job: ui.job }, { signal })
  root.textContent = last.number === null ? 'never succeeded' : `#${last.number}`
  return ui.watch('lastSuccess', { job: ui.job }, (answer, error) => {
    root.textContent = answer ? `#${answer.number} at ${answer.timestamp}` : String(error?.message)
  })
}

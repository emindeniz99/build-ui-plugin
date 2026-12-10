// What the host page does around a form: how host.js gets loaded, what the page shows
// while a form loads, and what happens to the value when the controller refuses it.
import { test, expect } from '@playwright/test';
import { pipelineJob, build, watch } from './jenkins.mjs';

test('a form in core\'s in-page Build dialog mounts, although core loads host.js there as a classic script', async ({ page, request }) => {
  // The "New job page" experiment puts the build form in a lazy dialog (lib/layout/dialog.jelly).
  // Core's renderOnDemand sets the markup with innerHTML, which runs no script, and then loads each
  // <script src> of it with loadScript: a classic script, whatever its type attribute says, and once
  // per tag. A host.js that only works as a module leaves everyone in that dialog with raw JSON.
  const form = (name) => `uiParameter(name: '${name}', runtime: 'none', module: '''export default function mount({ root, ui }) {
    root.innerHTML = '<label>${name} <input></label>'
    root.querySelector('input').addEventListener('input', (e) => ui.setValue({ typed: e.target.value }))
  }''')`;
  await pipelineJob(request, 'dialog', `
    pipeline { agent none
      parameters { ${form('ONE')}
        ${form('TWO')} }
      stages { stage('s') { steps { echo 'ok' } } } }`);
  await build(request, 'dialog');
  const problems = await watch(page);
  const looks = [];
  page.on('request', (r) => { if (r.url().endsWith('/jenkins-look.css')) looks.push(r.url()); });
  await page.goto('job/dialog/');
  await page.evaluate(async () => {
    const html = await (await fetch('build?delay=0sec')).text();
    const markup = new DOMParser().parseFromString(html, 'text/html').querySelector('form[name="parameters"]').outerHTML;
    const holder = document.createElement('div');
    holder.innerHTML = markup;
    document.getElementById('main-panel').append(holder);
    await new Promise((done) => window.evalInnerHtmlScripts(markup, done));
  });

  await expect(page.locator('.build-ui-root[data-mounted="true"]')).toHaveCount(2);
  await expect(page.locator('textarea.build-ui-value').first()).toBeHidden();
  await page.getByLabel('TWO').fill('x');
  await expect(page.locator('textarea.build-ui-value').nth(1)).toHaveValue(/"typed": "x"/);
  // Two script tags, so core loaded host.js twice. It must start once: each start watches the whole page.
  expect(looks).toHaveLength(1);
  expect(problems, problems.join('\n')).toEqual([]);
});

for (const sandbox of [false, true]) {
  const where = sandbox ? 'in a sandboxed frame' : 'in the page';
  // The module of a form: from the content store on the page, through a one-time token in the frame.
  const moduleURL = sandbox ? '**/build-ui-sandbox/module/*.mjs' : '**/build-ui/*.mjs';

  test(`a form that is still loading says so in place of the JSON field, and gives the field back when loading fails, ${where}`, async ({ page, request }) => {
    // Raw JSON where a deploy form should be reads as a broken page, and a sandboxed form showed nothing
    // at all until its frame had started. A person on a slow line must see that the form is on its way.
    const name = `loading-${sandbox ? 'boxed' : 'direct'}`;
    await pipelineJob(request, name, `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none',
          module: 'export default function mount({ root }) { root.innerHTML = "<label>Ready <input></label>" }') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, name);
    const root = page.locator('.build-ui-root');
    const line = root.getByText('Loading the form…');
    const textarea = page.locator('textarea.build-ui-value');

    let release;
    const gate = new Promise((resolve) => { release = resolve; });
    await page.route(moduleURL, async (route) => { await gate; await route.continue(); });
    const requested = page.waitForRequest(moduleURL);
    await page.goto(`job/${name}/build?delay=0sec`, { waitUntil: 'domcontentloaded' });
    await requested;
    await expect(line).toBeVisible();
    await expect(root).toHaveAttribute('aria-busy', 'true');
    await expect(textarea).toBeHidden();
    release();
    await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
    await expect(line).toHaveCount(0);
    await expect(root).not.toHaveAttribute('aria-busy');

    // The module does not arrive: the JSON field is the way to start the build, so it must come back.
    await page.unroute(moduleURL);
    await page.route(moduleURL, (route) => route.abort());
    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(page.getByRole('alert')).toContainText('This form could not load');
    await expect(textarea).toBeVisible();
    await expect(line).toHaveCount(0);
    await expect(root).not.toHaveAttribute('aria-busy');
  });

  test(`ui.setValue(undefined) throws and says so under the form, and the value stays what it was, ${where}`, async ({ page, request }) => {
    // JSON has no undefined. The page used to put the text "undefined" in the field, which the controller
    // refuses as "not JSON" on submit; the frame kept the old value and told nobody. Either way the form
    // looked alive to its author and the build got something else.
    const name = `undefined-${sandbox ? 'boxed' : 'direct'}`;
    await pipelineJob(request, name, `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none', module: '''export default function mount({ root, ui }) {
          root.innerHTML = '<button type="button" name="good">good</button><button type="button" name="bad">bad</button>'
          root.querySelector('[name=good]').addEventListener('click', () => ui.setValue({ picked: true }))
          root.querySelector('[name=bad]').addEventListener('click', () => ui.setValue(undefined))
        }''') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, name);
    const thrown = [];
    page.on('pageerror', (e) => thrown.push(`${e.name}: ${e.message}`));
    await page.goto(`job/${name}/build?delay=0sec`);
    const form = sandbox ? page.frameLocator('.build-ui-root iframe') : page.locator('.build-ui-root');
    const textarea = page.locator('textarea.build-ui-value');
    await form.locator('[name=good]').click();
    await expect(textarea).toHaveValue(/"picked": true/);

    await form.locator('[name=bad]').click();
    await expect(form.getByRole('alert')).toContainText('ui.setValue(undefined): JSON has no undefined');
    // Nothing caught it, so the browser's console has it with the line of the module.
    await expect.poll(() => thrown).toEqual([expect.stringMatching(/^TypeError: ui\.setValue\(undefined\)/)]);
    expect(JSON.parse(await textarea.inputValue())).toEqual({ picked: true });

    // The next value the form sets is the value again, so the line goes.
    await form.locator('[name=good]').click();
    await expect(form.getByRole('alert')).toHaveCount(0);
  });
}

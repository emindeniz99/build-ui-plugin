// What the host page does around a form: how host.js gets loaded, what the page shows
// while a form loads, and what happens to the value when the controller refuses it.
import { test, expect } from '@playwright/test';
import { pipelineJob, build, watch, waitForBuild, consoleText } from './jenkins.mjs';

// Where host.js keeps a submitted value: the job, the path the form submits to, and the parameter.
const keyOf = (baseURL, job, path, parameter) => `build-ui:${job}:${new URL(path, baseURL).pathname}#${parameter}`;

// The first press only shows what is wrong with the value (check.spec.mjs); the second one sends it all the same.
async function pressTwice(page, submit, button = 'Build') {
  await page.getByRole('button', { name: button, exact: true }).click();
  await expect(page.locator('.build-ui-error')).toContainText('Jenkins would refuse this value');
  return submit();
}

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
  // Exact: the JSON field next to the form is named "TWO as JSON".
  await page.getByLabel('TWO', { exact: true }).fill('x');
  await expect(page.locator('textarea.build-ui-value').nth(1)).toHaveValue(/"typed": "x"/);
  // Two script tags, so core loaded host.js twice. It must start once: each start watches the whole page.
  expect(looks).toHaveLength(1);
  expect(problems, problems.join('\n')).toEqual([]);
});

test('Build in core\'s in-page Build dialog waits for a form that is still loading', async ({ page, request }) => {
  // The 2.580 line's "New job page" opens Build with Parameters through a dialog-opener whose dialog-url is
  // parametersDefinitionProperty/dialog. Core's dialog code puts the form in with its own submit listener, which
  // posts the form with fetch, before host.js runs. A hold that only cancels the browser's submit leaves that
  // fetch going: Build pressed while the form loads starts a build with a value nobody has seen.
  // The experiment is a per-user flag and hpi:run has no user, so this calls what the opener calls.
  await pipelineJob(request, 'dialog-hold', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'none', defaultJson: '{"from":"default"}',
        module: 'export default function mount({ root, ui }) { root.textContent = "ready"; ui.setValue({ from: "form" }) }') }
      stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  await build(request, 'dialog-hold');
  test.skip((await request.get('job/dialog-hold/parametersDefinitionProperty/dialog')).status() === 404,
    'this Jenkins line has no in-page Build dialog');
  const problems = await watch(page);
  const posts = [];
  page.on('request', (r) => { if (r.method() === 'POST' && /\/job\/dialog-hold\/build\b/.test(r.url())) posts.push(r.url()); });
  let release;
  const gate = new Promise((resolve) => { release = resolve; });
  await page.route('**/build-ui/*.mjs', async (route) => { await gate; await route.continue(); });
  await page.goto('job/dialog-hold/');
  await page.evaluate(() => window.dialog.wizard('parametersDefinitionProperty/dialog',
    { minWidth: 'min(550px, 100vw)', preventCloseOnOutsideClick: true }));
  const root = page.locator('dialog .build-ui-root');
  await expect(root).toHaveAttribute('aria-busy', 'true');
  const buildButton = page.locator('dialog').getByRole('button', { name: 'Build', exact: true });
  await buildButton.click();
  // A build would be posted at once; give its request time to show.
  await page.waitForTimeout(1000);
  expect(posts).toEqual([]);
  release();
  await expect(page.locator('dialog .build-ui-root[data-mounted="true"]')).toBeVisible();
  await buildButton.click();
  await waitForBuild(request, 'dialog-hold', 2);
  expect(await consoleText(request, 'dialog-hold', 2)).toContain('CFG={"from":"form"}');
  expect(problems, problems.join('\n')).toEqual([]);
});

test('the host fetches a form\'s module before it imports it, and Chromium and Firefox download the module once', async ({ page, request, browserName }) => {
  // The fetch keeps a module that never arrives from holding the page's load event in Firefox and WebKit (design.md
  // section 2, rule 6). The import after it must come from the browser's cache, or every form costs a second download.
  // WebKit reports the import with the fetch's bytes (CI run 48772209492): a second download, or a cache hit it does
  // not report as one. This asserts each engine's measured behaviour, so a change in any engine shows.
  await pipelineJob(request, 'fetched-once', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'none', module: 'export default function mount({ root }) { root.textContent = "ready" }') }
      stages { stage('s') { steps { echo 'ok' } } } }`);
  await build(request, 'fetched-once');
  await page.goto('job/fetched-once/build?delay=0sec');
  await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
  // A resource the browser answered from its cache transfers 0 bytes.
  const loads = await page.evaluate(() => performance.getEntriesByType('resource')
    .filter((e) => /\/build-ui\/[0-9a-f]{64}\.mjs$/.test(new URL(e.name).pathname))
    .map((e) => ({ by: e.initiatorType, bytes: e.transferSize })));
  expect(loads.filter((load) => load.bytes > 0), JSON.stringify(loads)).toHaveLength(browserName === 'webkit' ? 2 : 1);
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
    // Build pressed now would start a build with a default nobody has seen: the page holds the submit.
    // The hold stops the form's other listeners, so this one listens first and reads the result after dispatch.
    await page.evaluate(() => window.addEventListener('submit', (e) => {
      setTimeout(() => { window.heldSubmit = e.defaultPrevented; });
    }, true));
    await page.getByRole('button', { name: 'Build', exact: true }).click();
    await expect.poll(() => page.evaluate(() => window.heldSubmit)).toBe(true);
    await expect(line).toBeVisible();
    release();
    await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
    await expect(line).toHaveCount(0);
    await expect(root).not.toHaveAttribute('aria-busy');
    // Loaded, Build goes through.
    await page.getByRole('button', { name: 'Build', exact: true }).click();
    await waitForBuild(request, name, 2);

    // The module does not arrive: the JSON field is the way to start the build, so it must come back.
    await page.unroute(moduleURL);
    await page.route(moduleURL, (route) => route.abort());
    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(page.getByRole('alert')).toContainText('This form could not load');
    await expect(textarea).toBeVisible();
    await expect(line).toHaveCount(0);
    await expect(root).not.toHaveAttribute('aria-busy');
  });

  // What stalls: the module, which never arrives, or in the page also the form's mount, which never returns.
  for (const stall of sandbox ? ['module'] : ['module', 'mount']) {
    test(`a form still loading after 5 s offers the JSON field, and Build sends what was entered there, ${where}, when its ${stall} stalls`, async ({ page, request }) => {
      // A load that stalls left "Loading the form…" for good, with Build held and no JSON field: no way to
      // start the build at all. In Firefox and WebKit a module import in flight in the page also held the
      // page's load event, and Jenkins wires its form (crumb, JSON field) only then: the button showed the
      // field, but Build started nothing until the module arrived (CI run 48732365490; design.md section 2,
      // rule 6). Chromium does not hold load for it, and the framed form imports after its frame's load.
      const name = `stalled-${sandbox ? 'boxed' : 'direct'}-${stall}`;
      const module = stall === 'mount'
        ? 'export default function mount({ root }) { root.textContent = "starting"; return new Promise(() => {}) }'
        : 'export default function mount({ root }) { root.textContent = "ready" }';
      await pipelineJob(request, name, `
        pipeline { agent none
          parameters { uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none', defaultJson: '{"from":"default"}',
            module: '${module}') }
          stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
      await build(request, name);
      const root = page.locator('.build-ui-root');
      const textarea = page.locator('textarea.build-ui-value');
      const asJson = page.getByRole('button', { name: 'Enter the value as JSON instead' });

      if (stall === 'module') await page.route(moduleURL, () => {});
      await page.goto(`job/${name}/build?delay=0sec`, { waitUntil: 'domcontentloaded' });
      await expect(root).toHaveAttribute('aria-busy', 'true');
      await expect(asJson).toBeVisible({ timeout: 10_000 });
      if (stall === 'module') await expect(root.getByText('Still loading.')).toBeVisible();
      await expect.poll(() => page.evaluate(() => document.readyState), { message: 'the page\'s load must not wait for the form' })
        .toBe('complete');
      await asJson.click();
      await expect(textarea).toBeVisible();
      await expect(textarea).toBeFocused();
      await expect(root).not.toHaveAttribute('aria-busy');
      await expect(asJson).toHaveCount(0);
      await textarea.fill('{"from":"json"}');
      await page.getByRole('button', { name: 'Build', exact: true }).click();
      await waitForBuild(request, name, 2);
      expect(await consoleText(request, name, 2)).toContain('CFG={"from":"json"}');
    });
  }

  test(`a form that loads after the 5 s JSON button appeared takes the button away, ${where}`, async ({ page, request }) => {
    // The button stayed under the working form, and pressing it threw that form away for the JSON field.
    const name = `slow-${sandbox ? 'boxed' : 'direct'}`;
    await pipelineJob(request, name, `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none',
          module: 'export default function mount({ root }) { root.textContent = "ready" }') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, name);
    const asJson = page.getByRole('button', { name: 'Enter the value as JSON instead' });
    let release;
    const gate = new Promise((resolve) => { release = resolve; });
    await page.route(moduleURL, async (route) => { await gate; await route.continue(); });
    await page.goto(`job/${name}/build?delay=0sec`, { waitUntil: 'domcontentloaded' });
    await expect(asJson).toBeVisible({ timeout: 10_000 });
    release();
    await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
    await expect(asJson).toHaveCount(0);
    await expect(page.locator('textarea.build-ui-value')).toBeHidden();
  });

  test(`a form whose mount returns after the JSON button leaves the JSON field alone and starts no query, ${where}`, async ({ page, request }) => {
    // The JSON button gives up the form by aborting its signal, but a mount still running (one that waits for
    // its custom elements or a slow import) went on. When it returned, its ui.setValue wrote over what was
    // typed in the JSON field, so Build sent the form's value, and the ui.watch it started polled
    // /build-ui/query for as long as the page stayed open; a ui.query with a signal of its own went out too.
    // In the frame the button removes the frame, and a mount there never returns: that is what keeps the
    // frame's copy out of this.
    const name = `late-mount-${sandbox ? 'boxed' : 'direct'}`;
    await pipelineJob(request, name, `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none', defaultJson: '{"from":"default"}',
          module: '''export default async function mount({ root, ui }) {
            root.textContent = "starting"
            await new Promise((resume) => { globalThis.resumeMount = resume })
            ui.setValue({ from: "form" })
            ui.query("jenkinsRuns", { job: ui.job, limit: 1 }, { signal: new AbortController().signal }).catch(() => {})
            ui.watch("jenkinsRuns", { job: ui.job, limit: 1 }, () => {}, { every: 5000 })
            globalThis.mountReturned = true
          }''') }
        stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
    await build(request, name);
    const textarea = page.locator('textarea.build-ui-value');
    const asJson = page.getByRole('button', { name: 'Enter the value as JSON instead' });
    const queries = [];
    page.on('request', (r) => { if (r.url().includes('/build-ui/query/')) queries.push(r.url()); });

    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(asJson).toBeVisible({ timeout: 10_000 });
    await asJson.click();
    await textarea.fill('{"from":"json"}');
    if (sandbox) {
      await expect(page.locator('.build-ui-root iframe')).toHaveCount(0);
    } else {
      await page.evaluate(() => window.resumeMount());
      await expect.poll(() => page.evaluate(() => window.mountReturned)).toBe(true);
    }
    // A query would have started at once; give its request time to show.
    await page.waitForTimeout(1000);
    expect(queries).toEqual([]);
    await expect(textarea).toHaveValue('{"from":"json"}');
    await page.getByRole('button', { name: 'Build', exact: true }).click();
    await waitForBuild(request, name, 2);
    expect(await consoleText(request, name, 2)).toContain('CFG={"from":"json"}');
  });

  test(`an input step's Abort goes through while its form is still loading, and Proceed waits for the form, ${where}`, async ({ page, request }) => {
    // The host holds the submit of the form around a form that is still loading, so that Build cannot send a
    // default nobody has seen. On an input step the same form holds Abort (pipeline-input-step's
    // <f:submit name="abort">), which sends no value: whoever wanted to stop the build had to wait for the
    // form, and for good when its code never came.
    const name = `input-abort-${sandbox ? 'boxed' : 'direct'}`;
    await pipelineJob(request, name, `
      def cfg = input message: 'Configure the release', parameters: [uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none',
        module: 'export default function mount({ root }) { root.textContent = "ready" }')]
      echo "INPUT=\${cfg}"`);
    const n = await build(request, name, { finished: false });
    await expect.poll(async () => (await consoleText(request, name, n)).includes('Input requested'),
      { timeout: 60_000 }).toBe(true);
    const root = page.locator('.build-ui-root');

    await page.route(moduleURL, () => {});
    await page.goto(`job/${name}/${n}/input/`, { waitUntil: 'domcontentloaded' });
    await expect(root).toHaveAttribute('aria-busy', 'true');
    // Jenkins adds the crumb to its forms on load.
    await expect.poll(() => page.evaluate(() => document.readyState)).toBe('complete');
    // The hold stops the form's other listeners, so this one listens first and reads the result after dispatch.
    await page.evaluate(() => window.addEventListener('submit', (e) => {
      setTimeout(() => { window.held = [...(window.held || []), e.defaultPrevented]; });
    }, true));
    await page.getByRole('button', { name: 'Proceed' }).click();
    await expect.poll(() => page.evaluate(() => window.held)).toEqual([true]);
    await Promise.all([
      page.waitForRequest((r) => r.method() === 'POST' && r.url().endsWith('/submit'), { timeout: 10_000 }),
      page.getByRole('button', { name: 'Abort' }).click(),
    ]);
    await waitForBuild(request, name, n);
    const { result } = await (await request.get(`job/${name}/${n}/api/json?tree=result`)).json();
    expect(result).toBe('ABORTED');
    expect(await consoleText(request, name, n)).not.toContain('INPUT=');
  });

  test(`a value entered in the JSON field after 5 s comes back after a refused submit, as it was typed, ${where}`, async ({ page, request, baseURL }) => {
    // The JSON button gives up the form, and with it went the listener that keeps the value for a refusal:
    // the 400 page said "it keeps what you entered" and the form came back with its default. A text that is
    // not JSON was lost after any JSON field, because only JSON was put back.
    const name = `stalled-refused-${sandbox ? 'boxed' : 'direct'}`;
    const module = sandbox
      ? 'export default function mount({ root }) { root.textContent = "ready" }'
      : 'export default function mount({ root }) { root.textContent = "starting"; return new Promise(() => {}) }';
    await pipelineJob(request, name, `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none', defaultJson: '{"name":"start"}',
          schema: '{"type":"object","properties":{"name":{"type":"string","maxLength":5}}}',
          module: '${module}') }
        stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
    await build(request, name);
    const textarea = page.locator('textarea.build-ui-value');
    const asJson = page.getByRole('button', { name: 'Enter the value as JSON instead' });
    const kept = () => page.evaluate(() => Object.keys(sessionStorage).filter((k) => k.startsWith('build-ui:')));
    const toJson = async () => {
      await expect(asJson).toBeVisible({ timeout: 10_000 });
      await asJson.click();
      await expect(textarea).toBeVisible();
    };
    const submit = async () => {
      const [answer] = await Promise.all([
        page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes(`/job/${name}/build`)),
        // The answer arrives before its page is shown, and a goto or goBack in between is cut off (seen in
        // WebKit). The URL cannot tell the two pages apart: Build posts to the address of its own form.
        page.waitForEvent('framenavigated', (frame) => frame === page.mainFrame()),
        page.getByRole('button', { name: 'Build', exact: true }).click(),
      ]);
      await page.waitForLoadState();
      return answer.status();
    };
    const submitRefused = () => pressTwice(page, submit);

    if (sandbox) await page.route(moduleURL, () => {});
    await page.goto(`job/${name}/build?delay=0sec`);
    await toJson();
    await textarea.fill('{"name":"far too long"}');
    expect(await submitRefused()).toBe(400);
    await expect(page.locator('#main-panel')).toContainText('Go back to the form: it keeps what you entered.');
    expect(await kept()).toEqual([keyOf(baseURL, name, `job/${name}/build`, 'CFG')]);
    // The form loads again with that value as its start, and its JSON field holds it.
    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(page.locator('.build-ui-refused')).toContainText('/name: must have at most 5 characters');
    await toJson();
    expect(JSON.parse(await textarea.inputValue())).toEqual({ name: 'far too long' });

    // Not JSON: no form can show it, so the JSON field comes back at once with the text as it was.
    await textarea.fill('{"name": "ok",');
    expect(await submitRefused()).toBe(400);
    await expect(page.locator('#main-panel')).toContainText('is not valid JSON');
    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(textarea).toBeVisible();
    await expect(textarea).toHaveValue('{"name": "ok",');
    await expect(page.locator('.build-ui-root')).not.toHaveAttribute('aria-busy');

    await textarea.fill('{"name":"ok"}');
    expect(await submit()).toBeLessThan(400);
    await waitForBuild(request, name, 2);
    expect(await consoleText(request, name, 2)).toContain('CFG={"name":"ok"}');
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
    await expect(form.locator('.build-ui-error')).toContainText('ui.setValue(undefined): JSON has no undefined');
    // Nothing caught it, so the browser's console has it with the line of the module.
    await expect.poll(() => thrown).toEqual([expect.stringMatching(/^TypeError: ui\.setValue\(undefined\)/)]);
    expect(JSON.parse(await textarea.inputValue())).toEqual({ picked: true });

    // The next value the form sets is the value again, so the line goes.
    await form.locator('[name=good]').click();
    await expect(form.getByRole('alert')).toHaveCount(0);
  });

  test(`after a refused submit Jenkins shows the reason on a page of its own, and the form comes back with what was entered, ${where}`, async ({ page, request, baseURL }) => {
    // Someone who filled a long form and got one field wrong must not start again from the defaults,
    // whether they press Back or follow the breadcrumb. And the form of the next build must not open
    // with the values of this one.
    const name = `refused-${sandbox ? 'boxed' : 'direct'}`;
    await pipelineJob(request, name, `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none', defaultJson: '{"name":"start"}',
          schema: '{"type":"object","properties":{"name":{"type":"string","maxLength":5}}}',
          module: '''export default function mount({ root, ui }) {
            root.innerHTML = '<label>Name <input></label>'
            const input = root.querySelector('input')
            input.value = ui.value.name
            input.addEventListener('input', () => ui.setValue({ name: input.value }))
          }''') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, name);
    const form = sandbox ? page.frameLocator('.build-ui-root iframe') : page.locator('.build-ui-root');
    const input = form.getByLabel('Name');
    const kept = () => page.evaluate(() => Object.keys(sessionStorage).filter((k) => k.startsWith('build-ui:')));
    const submit = async () => {
      const [answer] = await Promise.all([
        page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes(`/job/${name}/build`)),
        // The answer arrives before its page is shown, and a goto or goBack in between is cut off (seen in
        // WebKit). The URL cannot tell the two pages apart: Build posts to the address of its own form.
        page.waitForEvent('framenavigated', (frame) => frame === page.mainFrame()),
        page.getByRole('button', { name: 'Build', exact: true }).click(),
      ]);
      await page.waitForLoadState();
      return answer.status();
    };
    const submitRefused = () => pressTwice(page, submit);

    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(input).toHaveValue('start');
    await input.fill('far too long');
    expect(await submitRefused()).toBe(400);
    // Jenkins's own page: the reason, the job in the breadcrumbs, nothing of the form.
    await expect(page.getByRole('heading', { name: 'Error' })).toBeVisible();
    // It says that Back keeps the input, which the next step shows to be true.
    await expect(page.locator('#main-panel')).toContainText("Invalid value for parameter 'CFG': /name: must have at most 5 characters."
      + ' Go back to the form: it keeps what you entered.');
    await expect(page.locator('.build-ui-root')).toHaveCount(0);

    await page.goBack();
    await expect(input).toHaveValue('far too long');
    // The reason stays in view next to the form, outside its root (and its frame).
    await expect(page.locator('.build-ui-refused')).toContainText("Invalid value for parameter 'CFG': /name: must have at most 5 characters");
    // Kept while the controller says it refused this form, so a reload does not lose it either.
    expect(await kept()).toEqual([keyOf(baseURL, name, `job/${name}/build`, 'CFG')]);
    await page.reload();
    await expect(input).toHaveValue('far too long');

    // Refused again, and back by the links this time: breadcrumb, then Build with Parameters.
    await input.fill('still too long');
    expect(await submitRefused()).toBe(400);
    await page.locator('#breadcrumbBar').getByRole('link', { name, exact: true }).click();
    await page.getByRole('link', { name: 'Build with Parameters' }).click();
    await expect(input).toHaveValue('still too long');
    await expect(page.locator('.build-ui-refused')).toBeVisible();

    // Corrected and accepted: the next form starts from the default.
    await input.fill('ok');
    expect(await submit()).toBeLessThan(400);
    await waitForBuild(request, name, 2);
    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(input).toHaveValue('start');
    await expect(page.locator('.build-ui-refused')).toHaveCount(0);
    expect(await kept()).toEqual([]);
  });
}

test('the page keeps a submitted value per job and parameter, and none over 256 KiB', async ({ page, request, baseURL }) => {
  // The value waits in the browser's sessionStorage for a refusal. A parameter of the same name in another
  // job must not get it, and one huge value must not fill the storage that every form on this Jenkins shares.
  await pipelineJob(request, 'kept', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'none', module: 'export default function mount({ root }) { root.textContent = "ready" }') }
      stages { stage('s') { steps { echo 'ok' } } } }`);
  await build(request, 'kept');
  await page.goto('job/kept/build?delay=0sec');
  await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
  // Submits without leaving the page, so the test can read what the page kept.
  const keptFor = (value) => page.evaluate(async (v) => {
    sessionStorage.clear();
    const form = document.querySelector('form[name="parameters"]');
    // The submit comes after the page has asked the controller about the value.
    const submitted = new Promise((done) => form.addEventListener('submit', (e) => { e.preventDefault(); done(); }, { once: true }));
    document.querySelector('textarea.build-ui-value').value = v;
    form.requestSubmit();
    await submitted;
    return Object.fromEntries(Object.entries(sessionStorage).filter(([k]) => k.startsWith('build-ui:')).map(([k, kept]) => [k, kept.length]));
  }, value);
  const small = JSON.stringify({ pad: 'x'.repeat(1000) });
  const key = keyOf(baseURL, 'kept', 'job/kept/build', 'CFG');
  expect(await keptFor(small)).toEqual({ [key]: small.length });
  expect(await keptFor(JSON.stringify({ pad: 'x'.repeat(262144 - 10) }))).toEqual({ [key]: 262144 });
  expect(await keptFor(JSON.stringify({ pad: 'x'.repeat(262144 - 9) }))).toEqual({});
});

test('a value kept for one form of a job is neither dropped nor put back by another form with a parameter of that name', async ({ page, request, baseURL }) => {
  // Build with Parameters and an input step of one job can each have a CFG. The page kept one entry per job and
  // parameter, so opening one of those forms after the other's refused submit removed the entry, and the refused
  // form came back with its default although the 400 page had said it keeps what was entered.
  const name = 'two-forms';
  const param = (start) => `uiParameter(name: 'CFG', runtime: 'none', defaultJson: '{"name":"${start}"}',
    schema: '{"type":"object","properties":{"name":{"type":"string","maxLength":5}}}',
    module: '''export default function mount({ root, ui }) {
      root.innerHTML = '<label>Name <input></label>'
      const input = root.querySelector('input')
      input.value = ui.value.name
      input.addEventListener('input', () => ui.setValue({ name: input.value }))
    }''')`;
  await pipelineJob(request, name, `
    properties([parameters([${param('build')}])])
    def cfg = input message: 'Configure', parameters: [${param('input')}]
    echo "INPUT=\${cfg}"`);
  const n = await build(request, name, { finished: false });
  await expect.poll(async () => (await consoleText(request, name, n)).includes('Input requested'), { timeout: 60_000 }).toBe(true);
  const input = page.locator('.build-ui-root').getByLabel('Name');
  const kept = () => page.evaluate(() => Object.keys(sessionStorage).filter((k) => k.startsWith('build-ui:')));
  const submit = async (button, url) => {
    const [answer] = await Promise.all([
      page.waitForResponse((r) => r.request().method() === 'POST' && url.test(r.url())),
      // The answer arrives before its page is shown, and a goto in between is cut off (seen in WebKit).
      // The URL cannot tell the two pages apart: Build posts to the address of its own form.
      page.waitForEvent('framenavigated', (frame) => frame === page.mainFrame()),
      page.getByRole('button', { name: button, exact: true }).click(),
    ]);
    await page.waitForLoadState();
    return answer.status();
  };

  // Build refused, then the input step opened: it starts from its own default and leaves Build's entry alone.
  await page.goto(`job/${name}/build?delay=0sec`);
  await input.fill('far too long');
  expect(await pressTwice(page, () => submit('Build', /\/build\?/))).toBe(400);
  await page.goto(`job/${name}/${n}/input/`);
  await expect(input).toHaveValue('input');
  await page.goto(`job/${name}/build?delay=0sec`);
  await expect(input).toHaveValue('far too long');
  expect(await kept()).toEqual([keyOf(baseURL, name, `job/${name}/build`, 'CFG')]);

  // The other way round: the input step refused, then Build opened, which is no longer the refused form.
  await page.goto(`job/${name}/${n}/input/`);
  await input.fill('input too long');
  expect(await pressTwice(page, () => submit('Proceed', /\/submit$/), 'Proceed')).toBe(400);
  await page.goto(`job/${name}/build?delay=0sec`);
  await expect(input).toHaveValue('build');
  await page.goto(`job/${name}/${n}/input/`);
  await expect(input).toHaveValue('input too long');

  await input.fill('ok');
  expect(await submit('Proceed', /\/submit$/)).toBeLessThan(400);
  await waitForBuild(request, name, n);
  expect(await consoleText(request, name, n)).toContain('INPUT={"name":"ok"}');
});

test('a page removes what other jobs\' forms kept before any code loads, on a form and on a panel', async ({ page, request, baseURL }) => {
  // A value refused for one job waits in the tab's sessionStorage. The code of another job's form or panel,
  // opened later in that tab, runs on the same origin and must not read it, nor must whoever signs in next.
  const module = "export default function mount({ root }) { root.textContent = Object.keys(sessionStorage).filter((k) => k.startsWith('build-ui:')).sort().join(' ') || 'none' }";
  await pipelineJob(request, 'swept', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'none', module: '''${module}''') }
      stages { stage('s') { steps { uiPanel title: 'Keys', data: '{}', runtime: 'none', module: '''${module}''' } } } }`);
  const n = await build(request, 'swept');
  const keys = page.locator('.build-ui-root[data-mounted="true"]').locator('.build-ui-container');
  const mine = keyOf(baseURL, 'swept', 'job/swept/build', 'CFG');
  const fill = () => page.evaluate((key) => {
    sessionStorage.setItem('build-ui:someone-else:/jenkins/job/someone-else/build#CFG', '{"secret":1}');
    sessionStorage.setItem(key, '{"mine":1}');
    sessionStorage.setItem('not-ours', 'x');
  }, mine);
  const left = () => page.evaluate(() => Object.keys(sessionStorage).sort());

  // A build page with a panel: the other job's entry is gone before the panel's code runs; this job's stays.
  await page.goto(`job/swept/${n}/`);
  await fill();
  await page.reload();
  await expect(keys).toHaveText(mine);
  expect(await left()).toEqual([mine, 'not-ours']);

  // The job's form, not refused: its own entry goes too.
  await fill();
  await page.goto('job/swept/build?delay=0sec');
  await expect(keys).toHaveText('none');
  expect(await left()).toEqual(['not-ours']);
});

test('a panel that fails shows its data as indented text, not in a small field nobody can edit', async ({ page, request }) => {
  // The data is all a reader of the build page gets from a broken panel. A read-only field shows a few
  // lines of it on one long line and reads as a broken input; a panel has nothing to edit.
  await pipelineJob(request, 'panel-data', `
    uiPanel title: 'Deploy', data: '{"env":"staging","services":["api","web"]}', module: 'export default function mount() { throw new Error("boom") }'`);
  const n = await build(request, 'panel-data');
  await page.goto(`job/panel-data/${n}/`);
  await expect(page.getByRole('alert')).toContainText(/This panel could not load\..* Its data is shown below\.$/);
  const data = page.getByRole('group', { name: 'Deploy as JSON' });
  await expect(data).toHaveJSProperty('tagName', 'PRE');
  expect(await data.textContent()).toBe(JSON.stringify({ env: 'staging', services: ['api', 'web'] }, null, 2));
  await expect(page.locator('textarea.build-ui-value')).toBeHidden();
});

test('a parameter with only a schema draws a form: no runtime line and no JavaScript', async ({ page, request }) => {
  // The simplest Jenkinsfile. With the default runtime this parameter showed "runtime preact11-htm3
  // needs a module" over a JSON field, the first thing an administrator saw of the plugin.
  await pipelineJob(request, 'schema-only', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', schema: '''{
        "type": "object", "properties": { "env": { "enum": ["dev", "prod"], "title": "Environment" } } }''') }
      stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  await build(request, 'schema-only');
  const problems = await watch(page);
  await page.goto('job/schema-only/build?delay=0sec');
  await page.getByLabel('Environment').selectOption('prod');
  await page.getByRole('button', { name: 'Build', exact: true }).click();
  await waitForBuild(request, 'schema-only', 2);
  expect(await consoleText(request, 'schema-only', 2)).toContain('CFG={"env":"prod"}');
  expect(problems, problems.join('\n')).toEqual([]);
});

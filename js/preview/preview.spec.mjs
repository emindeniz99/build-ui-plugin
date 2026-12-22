// The preview in a real browser: the forms mount through the shipped host.js
// under Jenkins's enforced CSP, answer ui.query from the data file, and the
// value panel follows what the user does. Any CSP violation fails the test,
// because the same form would break on Jenkins.
import { test, expect } from '@playwright/test';
import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { startPreview } from './server.mjs';

const examples = fileURLToPath(new URL('../../examples/', import.meta.url));

async function open(page, options) {
  const logged = [];
  const preview = await startPreview({ port: 0, log: { log() {}, error: (m) => logged.push(m) }, ...options });
  const problems = [];
  page.on('console', (m) => { if (m.type() === 'error') problems.push(m.text()); });
  page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`));
  await page.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (e) => console.error(`CSP ${e.violatedDirective} ${e.blockedURI}`));
  });
  await page.goto(preview.url);
  return { preview, problems, logged };
}

test('the value panel shows a long one-line default whole', async ({ page }) => {
  // Before the first change the value is the defaultJson as written, often one line, and its end hid behind a scroll bar.
  await page.setViewportSize({ width: 360, height: 800 });
  const { preview } = await open(page, { target: path.join(examples, 'reference.Jenkinsfile'), data: path.join(examples, 'preview-data.json') });
  try {
    const json = page.locator('.preview-value[data-for="BUILD_CONFIG"] .preview-json');
    await expect(json).toContainText('"deploy"');
    expect(await json.evaluate((e) => e.scrollWidth - e.clientWidth)).toBe(0);
  } finally {
    await preview.close();
  }
});

const value = async (page, name) => JSON.parse(await page.locator(`.preview-value[data-for="${name}"] .preview-json`).textContent());

test('reference.Jenkinsfile: the form mounts, reads fixtures, and the value and verdict follow the user', async ({ page }) => {
  const { preview, problems, logged } = await open(page, {
    target: path.join(examples, 'reference.Jenkinsfile'), data: path.join(examples, 'preview-data.json'),
  });
  try {
    const panel = page.locator('.preview-value[data-for="BUILD_CONFIG"]');
    await expect(page.locator('input[name="branch"]')).toHaveValue('main');
    await expect(page.locator('ul.runs li')).toHaveText(['#7 running', '#6 SUCCESS']);
    await expect(panel).toHaveAttribute('data-valid', 'true');

    await page.locator('input[name="branch"]').fill('feature/x');
    await expect.poll(() => value(page, 'BUILD_CONFIG')).toEqual({ branch: 'feature/x', services: ['api'], deploy: false });

    // No service fails the schema's minItems; the panel shows the controller's message.
    await page.locator('input[name="api"]').uncheck();
    await expect(panel).toHaveAttribute('data-valid', 'false');
    await expect(panel.locator('.preview-errors li')).toHaveText(['/services: must have at least 1 item']);

    await page.locator('input[name="worker"]').check();
    await page.locator('input[name="deploy"]').check();
    await page.locator('select[name="env"]').selectOption('prod');
    await expect.poll(() => value(page, 'BUILD_CONFIG')).toEqual({ branch: 'feature/x', services: ['worker'], deploy: true, env: 'prod' });
    await expect(panel).toHaveAttribute('data-valid', 'true');
    // The fallback textarea is what Jenkins submits; host.js hides it once the form mounts.
    await expect(page.locator('textarea.build-ui-value')).toBeHidden();
    await expect(page.locator('.preview-csp')).toBeHidden();
    expect(problems, problems.join('\n')).toEqual([]);
    expect(logged, logged.join('\n')).toEqual([]);
  } finally {
    await preview.close();
  }
});

test('schema-form: a required text field the person clears is refused as missing, as before they typed', async ({ page }) => {
  // `required` asks only for the key, so a cleared field that sent "" let the build run without the value
  // the label marked required, while the same field left untouched was refused.
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-e2e-'));
  writeFileSync(path.join(dir, 'Jenkinsfile'), `uiParameter(name: 'DEPLOY', defaultJson: '{}', schema: '''{"type": "object",
  "required": ["ticket"],
  "properties": {"ticket": {"type": "string", "title": "Ticket"}, "note": {"type": "string", "title": "Note"},
    "address": {"type": "object", "title": "Address", "required": ["street"],
      "properties": {"street": {"type": "string", "title": "Street"}}}}}''')
`);
  const { preview, problems } = await open(page, { target: path.join(dir, 'Jenkinsfile') });
  try {
    const panel = page.locator('.preview-value[data-for="DEPLOY"]');
    await expect(panel.locator('.preview-errors li')).toHaveText(['/ticket: Ticket is required']);
    await page.getByLabel('Ticket').fill('OPS-1');
    await page.getByLabel('Note').fill('n');
    await expect.poll(() => value(page, 'DEPLOY')).toEqual({ ticket: 'OPS-1', note: 'n' });
    await expect(panel).toHaveAttribute('data-valid', 'true');
    await page.getByLabel('Ticket').fill('');
    // An optional field keeps "": the schema allows it and the author may mean it.
    await page.getByLabel('Note').fill('');
    await expect.poll(() => value(page, 'DEPLOY')).toEqual({ note: '' });
    await expect(panel).toHaveAttribute('data-valid', 'false');
    await expect(panel.locator('.preview-errors li')).toHaveText(['/ticket: Ticket is required']);
    // An optional object must not trap the person: clearing its required field takes the object away
    // again, or "address": {} would be refused for a street nobody has to give.
    await page.getByLabel('Street').fill('Main');
    await expect.poll(() => value(page, 'DEPLOY')).toEqual({ note: '', address: { street: 'Main' } });
    await page.getByLabel('Street').fill('');
    await expect.poll(() => value(page, 'DEPLOY')).toEqual({ note: '' });
    await expect(panel.locator('.preview-errors li')).toHaveText(['/ticket: Ticket is required']);
    expect(problems, problems.join('\n')).toEqual([]);
  } finally {
    await preview.close();
    rmSync(dir, { recursive: true });
  }
});

test('a CSP violation shows on the page and in the terminal, so the clean runs above mean something', async ({ page }) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-e2e-'));
  // Jenkins's policy has no 'unsafe-eval'; eval runtimes stop at exactly this.
  writeFileSync(path.join(dir, 'Jenkinsfile'), `uiParameter(name: 'EVAL', runtime: 'none', module: '''
export default function mount({ root, ui }) {
  try { new Function('return 1')(); root.textContent = 'eval ran' } catch (e) { root.textContent = 'eval blocked' }
  ui.setValue({ ok: true })
}''')
`);
  const { preview, logged } = await open(page, { target: path.join(dir, 'Jenkinsfile') });
  try {
    await expect(page.locator('.build-ui-container')).toHaveText('eval blocked');
    await expect(page.locator('.preview-csp li')).toHaveText([/^script-src blocked eval/]);
    await expect.poll(() => logged.join('\n')).toMatch(/CSP violation: script-src\S* blocked eval/);
  } finally {
    await preview.close();
    rmSync(dir, { recursive: true });
  }
});

test('a value that JSON cannot hold gets a warning next to the JSON, and the next whole value clears it', async ({ page }) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-e2e-'));
  // On Jenkins each of these is submitted changed and without a word: a Set as {}, NaN as null, a Date as
  // text, undefined and a function inside a value not at all. The form looks alive and the build gets
  // another value. Only setValue(undefined) itself is loud: it throws, on Jenkins and here.
  writeFileSync(path.join(dir, 'Jenkinsfile'), `uiParameter(name: 'LOSSY', runtime: 'none', module: '''
export default function mount({ root, ui }) {
  const values = {
    lossy: () => ({ services: new Set(['api']), replicas: NaN, when: new Date(0), note: undefined, hooks: [() => 1], env: 'dev' }),
    whole: () => ({ services: ['api'], text: JSON.stringify({ a: 1 }, null, 2) }),
    nothing: () => undefined,
    many: () => Array.from({ length: 8 }, () => undefined),
  }
  for (const [name, value] of Object.entries(values)) {
    const button = Object.assign(document.createElement('button'), { type: 'button', name, textContent: name })
    button.addEventListener('click', () => ui.setValue(value()))
    root.append(button)
  }
}''')
`);
  const { preview, problems } = await open(page, { target: path.join(dir, 'Jenkinsfile') });
  try {
    const lost = page.locator('.preview-value[data-for="LOSSY"] .preview-lost li');
    await expect(page.locator('button[name="lossy"]')).toBeVisible();
    await expect(lost).toHaveCount(0);
    await page.locator('button[name="lossy"]').click();
    await expect(lost).toHaveText([
      'setValue got a Set at /services; JSON keeps {}',
      'setValue got NaN at /replicas; JSON keeps null',
      'setValue got a Date at /when; JSON keeps "1970-01-01T00:00:00.000Z"',
      'setValue got undefined at /note; JSON drops the property',
      'setValue got a function at /hooks/0; JSON keeps null',
    ]);
    await expect.poll(() => value(page, 'LOSSY')).toEqual({ services: {}, replicas: null, when: '1970-01-01T00:00:00.000Z', hooks: [null], env: 'dev' });

    // A value JSON holds whole clears the lines, also when the module called JSON.stringify itself just before.
    await page.locator('button[name="whole"]').click();
    await expect(lost).toHaveCount(0);
    await expect.poll(() => value(page, 'LOSSY')).toEqual({ services: ['api'], text: '{\n  "a": 1\n}' });

    await page.locator('button[name="many"]').click();
    await expect(lost).toHaveCount(6);
    await expect(lost.last()).toHaveText('and 3 more');
    expect(problems, problems.join('\n')).toEqual([]);
    // host.js refuses undefined as the whole value: the form says so, the click handler gets a TypeError,
    // and the value next to the form stays the last one.
    const many = Array.from({ length: 8 }, () => null);
    await expect.poll(() => value(page, 'LOSSY')).toEqual(many);
    await page.locator('button[name="nothing"]').click();
    await expect(page.locator('.build-ui-error')).toContainText('ui.setValue(undefined): JSON has no undefined');
    expect(problems).toEqual([expect.stringMatching(/^pageerror: ui\.setValue\(undefined\)/)]);
    expect(JSON.parse(await page.locator('textarea.build-ui-value').inputValue())).toEqual(many);
  } finally {
    await preview.close();
    rmSync(dir, { recursive: true });
  }
});

test('an error thrown while a form loads is named with the line of the Jenkinsfile, on the page and in the terminal', async ({ page, browserName }) => {
  // The browser names the line as <hash>.mjs:3:35, in its console only. The author has a Jenkinsfile open,
  // not the module, and had to count lines from the opening quotes to find the statement.
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-e2e-'));
  const jenkinsfile = [
    'pipeline {',
    '  agent none',
    '  parameters {',
    "    uiParameter(name: 'INLINE', runtime: 'none', module: '''",
    // An escape that makes no line break leaves the lines as they are.
    'const digits = /^\\\\d+$/',
    'export default function mount({ root }) {',
    "  root.textContent = digits.test('1')",
    "  throw new Error('boom inline')",
    "}''')",
    "    uiParameter(name: 'ONE_FILE', runtime: 'none', html: '''",
    '<p>one file</p>',
    '<script type="module">',
    'export default function mount({ root }) {',
    '  root.noSuchFunction()',
    '}',
    "</script>''')",
    "    uiParameter(name: 'FOLDER', runtime: 'none', formFrom: 'forms/bad')",
    // A backslash at the line's end joins two lines in Groovy, so the literal's lines are not the module's.
    "    uiParameter(name: 'JOINED', runtime: 'none', module: '''\\",
    'const a = 1 + \\',
    '  1',
    'export default function mount() {',
    "  throw new Error('boom joined')",
    "}''')",
    '  }',
    '}',
    '',
  ];
  writeFileSync(path.join(dir, 'Jenkinsfile'), jenkinsfile.join('\n'));
  mkdirSync(path.join(dir, 'forms/bad'), { recursive: true });
  writeFileSync(path.join(dir, 'forms/bad/form.mjs'), "export default function mount() {\n\n  throw new Error('boom folder')\n}\n");
  const lineOf = (text) => jenkinsfile.findIndex((line) => line.includes(text)) + 1;
  const { preview, logged } = await open(page, { target: path.join(dir, 'Jenkinsfile'), root: dir });
  try {
    const thrown = (name) => page.locator(`.preview-value[data-for="${name}"] .preview-thrown`);
    await expect(thrown('INLINE')).toHaveText(`The form threw this error at Jenkinsfile:${lineOf('boom inline')}.`);
    await expect(thrown('ONE_FILE')).toHaveText(`The form threw this error at Jenkinsfile:${lineOf('noSuchFunction')}.`);
    await expect(thrown('FOLDER')).toHaveText('The form threw this error at forms/bad/form.mjs:3.');
    await expect(thrown('JOINED')).toHaveText(`The form threw this error at Jenkinsfile:${lineOf('boom joined')}.`);
    await expect.poll(() => [...logged].sort()).toEqual([
      `Jenkinsfile:${lineOf('boom joined')}: JOINED: this form could not load: boom joined`,
      // The engine words the TypeError; WebKit 27 adds where it happened (CI run 48667827262).
      `Jenkinsfile:${lineOf('noSuchFunction')}: ONE_FILE: this form could not load: root.noSuchFunction is not a function${
        browserName === 'webkit' ? ". (In 'root.noSuchFunction()', 'root.noSuchFunction' is undefined)" : ''}`,
      `Jenkinsfile:${lineOf('boom inline')}: INLINE: this form could not load: boom inline`,
      'forms/bad/form.mjs:3: FOLDER: this form could not load: boom folder',
    ].sort());
    // host.js still shows the message in the form, as on Jenkins.
    await expect(page.locator('.build-ui-error').first()).toContainText('boom inline');
  } finally {
    await preview.close();
    rmSync(dir, { recursive: true });
  }
});

// One page looks at several previews in turn. open() adds its listeners on every call, so the
// tests of the examples below start the preview themselves.
async function show(page, options, check) {
  const preview = await startPreview({ port: 0, log: { log() {}, error() {} }, ...options });
  try {
    await page.goto(preview.url);
    await check();
  } finally {
    await preview.close();
  }
}
const example = (name, data = path.join(examples, 'preview-data.json')) => ({ target: path.join(examples, `${name}.Jenkinsfile`), data });

// A query is slow on a busy controller and fails when the session ended. A card that then says
// "Nothing deployed yet", an empty list or a blank select states a fact nobody knows, and authors
// copy these files.
test('an example that waits for a query, or whose query failed, says so and never that there is nothing', async ({ page }) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-e2e-'));
  const failed = path.join(dir, 'failed.json');
  writeFileSync(failed, JSON.stringify({
    jenkinsRuns: { $error: 'no history today' }, gitRefs: { $error: 'no repository today' },
    dataSources: { providers: [], argoCdServers: [] },
  }));
  const slow = path.join(dir, 'slow.json');
  writeFileSync(slow, JSON.stringify({ gitRefs: {
    $delay: 1500, branches: [{ name: 'main', sha: 'a'.repeat(40), repository: 'https://git.example.com/app.git' }], tags: [], total: { branches: 1, tags: 0 },
  } }));
  const form = page.locator('.build-ui-root');
  const branch = form.locator('select[name="branch"]');
  try {
    await show(page, example('deploy-console', failed), async () => {
      await expect(form.getByRole('alert')).toHaveText('Could not load the deploy history: no history today');
      await expect(form.locator('.stop .state')).toHaveText(['Could not load', 'Could not load', 'Could not load']);
      await expect(form.locator('[data-service="web"] .caption')).toHaveText('Could not load');
      // "main has not passed staging yet" would be one more guess.
      await form.locator('label[data-env="prod"]').click();
      await expect(form.locator('label[data-env="prod"] input')).toBeChecked();
      await expect(form.locator('.note')).toHaveCount(0);
    });
    await show(page, example('parallel-envs', failed), async () => {
      await expect(form.getByRole('alert')).toHaveText('Could not load the build history: no history today');
      await expect(form.locator('[data-env="env-6"] .state')).toHaveText('Could not load');
    });
    await show(page, example('release', failed), async () => {
      await expect(form.getByRole('alert')).toHaveText('Could not load the branches and tags: no repository today');
      // The select keeps the value the form came with, so the build still gets the default branch.
      await expect(branch.locator('option:checked')).toHaveText('Could not load');
      await expect(branch).toHaveValue('main');
      await expect(branch).toBeDisabled();
    });
    await show(page, example('reference', failed), async () => {
      await expect(form.getByRole('alert')).toHaveText('Could not load the recent builds: no history today');
    });
    await show(page, example('release', slow), async () => {
      await expect(branch.locator('option:checked')).toHaveText('Loading…');
      await expect(branch.locator('option')).toHaveText(['main']);
      await expect(branch).toHaveValue('main');
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
});

// The value is what the build receives. A select that shows another tag, or none, lets a person
// start a build from a tag they never saw, and the controller then refuses it (x-git-ref).
test('the release example shows the tag it submits: with the shipped data, and when the tag is gone', async ({ page }) => {
  const form = page.locator('.build-ui-root');
  const baseTag = form.locator('select[name="baseTag"]');
  // The verdict next to the form checks x-git-ref against the data file, as Jenkins checks it against the repository.
  const panel = page.locator('.preview-value[data-for="RELEASE"]');
  await show(page, example('release'), async () => {
    await expect(baseTag).toBeEnabled();
    await expect(baseTag.locator('option:checked')).toHaveText('v1.0.0');
    await expect.poll(async () => (await value(page, 'RELEASE')).baseTag).toBe('v1.0.0');
    await expect(form.locator('.hint.bad')).toHaveCount(0);
    await expect(baseTag).not.toHaveAttribute('aria-describedby');
    await expect(form.locator('.caption')).toHaveText('Builds main and tags it v1.0.1.');
    await expect(panel).toHaveAttribute('data-valid', 'true');
    await expect(panel.locator('.preview-verdict')).toHaveText('The controller would accept this value.');
  });
  // Without a data file nothing says which refs exist, so the verdict does not promise that Jenkins accepts them.
  await show(page, { target: example('release').target }, async () => {
    await expect(panel).toHaveAttribute('data-valid', 'unchecked');
    await expect(panel.locator('.preview-verdict')).toHaveText('The controller would accept this value if its Git refs exist:');
    await expect(panel.locator('.preview-errors li')).toHaveText([
      "/branch: x-git-ref is not checked here, because the preview has no data file (--data). Jenkins refuses a branch that the job's repository does not have",
      "/baseTag: x-git-ref is not checked here, because the preview has no data file (--data). Jenkins refuses a tag that the job's repository does not have",
    ]);
  });
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-e2e-'));
  try {
    const gone = path.join(dir, 'gone.json');
    writeFileSync(gone, JSON.stringify({ gitRefs: {
      branches: [{ name: 'main', sha: 'a'.repeat(40), repository: 'https://git.example.com/app.git' }],
      tags: [{ name: 'v2.0.0', sha: 'b'.repeat(40), repository: 'https://git.example.com/app.git' }], total: { branches: 1, tags: 1 },
    } }));
    await show(page, example('release', gone), async () => {
      await expect(baseTag).toBeEnabled();
      // The default names a tag the list does not have. The form says so; it does not show v2.0.0 and send v1.0.0.
      await expect(baseTag.locator('option:checked')).toHaveText('v1.0.0 (not in the list)');
      await expect(baseTag).toHaveValue('v1.0.0');
      // It also says what follows, tied to the select, and the review promises no build while it lasts.
      const refusal = 'Jenkins refuses a tag the repository does not have. Pick one from the list.';
      await expect(form.locator('#baseTag-gone')).toHaveText(refusal);
      await expect(baseTag).toHaveAccessibleDescription(refusal);
      // The verdict agrees with the form: Jenkins would refuse this value.
      await expect(panel).toHaveAttribute('data-valid', 'false');
      await expect(panel.locator('.preview-verdict')).toHaveText('The controller would refuse this value:');
      await expect(panel.locator('.preview-errors li')).toHaveText(["/baseTag: 'v1.0.0' is not a tag of the repository, going by the gitRefs answers in gone.json. Jenkins asks the repository itself; if the ref exists there, add it to gone.json"]);
      await expect(form.locator('#branch-gone')).toHaveCount(0);
      await expect(form.locator('.review')).not.toContainText('Builds');
      await baseTag.selectOption('v2.0.0');
      await expect.poll(async () => (await value(page, 'RELEASE')).baseTag).toBe('v2.0.0');
      await expect(form.locator('#baseTag-gone')).toHaveCount(0);
      await expect(baseTag).not.toHaveAttribute('aria-describedby');
      await expect(form.locator('.caption')).toHaveText('Builds main and tags it v2.0.1.');
      await expect(panel).toHaveAttribute('data-valid', 'true');
    });
  } finally {
    rmSync(dir, { recursive: true });
  }
});

// A 22rem field inside a label that is as wide as its content held the whole form at 22rem, so a
// phone cut off the right-hand cards. The preview's column is 343 px wide at 375 px.
test('the example forms fit a phone: nothing reaches past the form at 375 px or 320 px', async ({ page }) => {
  const forms = {
    'deploy-console': ['[data-env="staging"] .when', 'ref'],
    'parallel-envs': ['[data-env="env-1"] .when', 'branch'],
    release: ['select[name="branch"]:enabled', 'override'],
  };
  for (const [name, [loaded, field]] of Object.entries(forms)) {
    await page.setViewportSize({ width: 1100, height: 800 });
    await show(page, example(name), async () => {
      await expect(page.locator(loaded)).toBeVisible();
      // On a wide screen the field keeps its 22rem.
      await expect(page.locator(`input[name="${field}"]`)).toHaveCSS('width', '352px');
      for (const width of [375, 320]) {
        await page.setViewportSize({ width, height: 800 });
        const past = await page.locator('.build-ui-root').evaluate((host) => {
          const edge = host.getBoundingClientRect().right + 0.5;
          return [...host.shadowRoot.querySelectorAll('*')].filter((el) => el.getBoundingClientRect().right > edge)
            .map((el) => `${el.localName}.${el.getAttribute('class') ?? ''}[${el.getAttribute('name') ?? ''}]`);
        });
        expect(past, `${name} at ${width} px`).toEqual([]);
        // The page around the form: a file path in the heading has no space to break at.
        const sideways = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
        expect(sideways, `the preview page scrolls sideways for ${name} at ${width} px`).toBe(0);
      }
    });
  }
});

// Forced colours (Windows High Contrast) repaint every colour and drop backgrounds and box shadows.
// A tick hidden by `color: transparent` then showed on every card, selected or not, and a focus drawn
// as a border colour or a glow did not show at all.
test('the example forms show what is selected and where the focus is without colour', async ({ page }) => {
  await page.emulateMedia({ forcedColors: 'active' });
  for (const name of ['deploy-console', 'parallel-envs', 'release']) {
    await show(page, example(name), async () => {
      const off = page.locator('input:not(:checked) + .face:has(.tick)').first();
      const on = page.locator('input:checked + .face:has(.tick)').first();
      await expect(off.locator('.tick svg')).toHaveCSS('visibility', 'hidden');
      await expect(on.locator('.tick svg')).toHaveCSS('visibility', 'visible');
      await expect(on).toHaveCSS('outline-style', 'solid');
      await expect(off).toHaveCSS('outline-style', 'none');
      // A pressed chip is a background and nothing else.
      if (name !== 'release') await expect(page.locator('.chip[aria-pressed="true"]')).toHaveCSS('outline-style', 'solid');
      // A Tab first, so the browser takes the focus that follows for the keyboard's.
      await page.keyboard.press('Tab');
      await off.locator('xpath=preceding-sibling::input').focus();
      await expect(off).toHaveCSS('outline-style', 'solid');
      await expect(off).toHaveCSS('outline-offset', '2px');
    });
  }
  // The switch and the segments are backgrounds too: a border gives the switch its shape back.
  await show(page, { target: path.join(examples, 'form-from/forms/deploy'), param: 'DEPLOY' }, async () => {
    await expect(page.locator('.seg input:checked + .face')).toHaveCSS('outline-style', 'solid');
    await expect(page.locator('.switch input')).toHaveCSS('border-top-style', 'solid');
    await page.keyboard.press('Tab');
    await page.locator('.switch input').focus();
    await expect(page.locator('.switch input')).toHaveCSS('outline-style', 'solid');
  });
  await show(page, example('parallel-envs'), async () => {
    await expect(page.locator('.switch input')).toHaveCSS('border-top-style', 'solid');
  });
});

// Without Jenkins's theme variables a form fell back to the light theme's values in jenkins-look.css, while the page
// followed a dark system: a text field showed white text on white.
test('a form sees the variables of Jenkins\'s light and dark theme, and the switch is remembered', async ({ page }) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-e2e-'));
  const fields = '<input id="text" value="main"><div id="card" style="color: var(--text-color); background: var(--card-background)">x</div>';
  writeFileSync(path.join(dir, 'Jenkinsfile'), [false, true].map((sandbox) =>
    `uiParameter(name: 'F${sandbox}', sandbox: ${sandbox}, runtime: 'none', html: '${fields}<script type="module">export default () => {}</script>')\n`).join(''));
  // Luminance of an element's text and background, read off a canvas, which every engine turns into sRGB.
  const looks = (locator) => locator.evaluate((el) => {
    const light = (color) => {
      const c = document.createElement('canvas').getContext('2d', { willReadFrequently: true });
      c.fillStyle = color;
      c.fillRect(0, 0, 1, 1);
      const [r, g, b] = [...c.getImageData(0, 0, 1, 1).data].map((v) => (v / 255 <= 0.04045 ? v / 255 / 12.92 : ((v / 255 + 0.055) / 1.055) ** 2.4));
      return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    };
    const { color, backgroundColor } = getComputedStyle(el);
    const [text, back] = [light(color), light(backgroundColor)];
    return { theme: back < 0.05 ? 'dark' : back > 0.9 ? 'light' : `background ${backgroundColor}`,
      readable: (Math.max(text, back) + 0.05) / (Math.min(text, back) + 0.05) >= 4.5 };
  });
  const expectTheme = async (theme) => {
    const forms = [page.locator('.build-ui-root[data-sandbox="false"]'), page.frameLocator('.build-ui-root iframe')];
    for (const [i, form] of forms.entries()) {
      for (const field of ['#text', '#card']) {
        await expect(form.locator(field)).toBeVisible();
        await expect.poll(() => looks(form.locator(field)), `${field} ${i ? 'in the sandboxed form' : ''}`).toEqual({ theme, readable: true });
      }
    }
    await expect.poll(() => looks(page.locator('body'))).toEqual({ theme, readable: true });
  };
  await page.emulateMedia({ colorScheme: 'dark' });
  const { preview, problems } = await open(page, { target: path.join(dir, 'Jenkinsfile') });
  try {
    const dark = page.getByLabel('Dark theme');
    await expect(dark).toBeChecked();
    await expectTheme('dark');
    // host.js passes the change on to a sandboxed form's frame, so the switch keeps what the forms hold.
    const typed = page.frameLocator('.build-ui-root iframe').locator('#text');
    await typed.fill('typed');
    await dark.click();
    await expectTheme('light');
    await expect(typed).toHaveValue('typed');
    await page.reload();
    await expect(dark).not.toBeChecked();
    await expectTheme('light');
    expect(problems, problems.join('\n')).toEqual([]);
  } finally {
    await preview.close();
    rmSync(dir, { recursive: true });
  }
});

test('formFrom folder: form.html renders split under CSP, and an edit reloads the page', async ({ page }) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-preview-e2e-'));
  cpSync(path.join(examples, 'form-from/forms/deploy'), dir, { recursive: true });
  const { preview, problems, logged } = await open(page, { target: dir, param: 'DEPLOY' });
  try {
    await expect(page.locator('.title')).toHaveText('Deploy');
    // The <style> of the single file reached the form's shadow root.
    await expect(page.locator('.segments')).toHaveCSS('display', 'grid');
    // jenkins-look.css reached it too: Jenkins's label weight, not the browser's default 400.
    await expect(page.locator('label.switch')).toHaveCSS('font-weight', '450');
    await page.locator('input[name="env"][value="staging"]').check();
    await page.locator('input[name="dryRun"]').uncheck();
    await expect(page.locator('.summary')).toHaveText('Deploy to staging');
    await expect.poll(() => value(page, 'DEPLOY')).toEqual({ env: 'staging', dryRun: false });
    await expect(page.locator('.preview-value[data-for="DEPLOY"]')).toHaveAttribute('data-valid', 'true');

    const form = path.join(dir, 'form.html');
    writeFileSync(form, readFileSync(form, 'utf8').replace('<strong>Deploy</strong>', '<strong>Deploy, edited</strong>'));
    await expect(page.locator('.title')).toHaveText('Deploy, edited');
    expect(problems, problems.join('\n')).toEqual([]);
    expect(logged, logged.join('\n')).toEqual([]);
  } finally {
    await preview.close();
    rmSync(dir, { recursive: true });
  }
});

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
    await expect(panel.locator('.preview-errors li')).toHaveText(['/services: must have at least 1 items']);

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
  // text, undefined and a function not at all. The form looks alive and the build gets another value.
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
    await page.locator('button[name="nothing"]').click();
    await expect(lost).toHaveText(['setValue got undefined; JSON keeps nothing']);
    expect(problems, problems.join('\n')).toEqual([]);
  } finally {
    await preview.close();
    rmSync(dir, { recursive: true });
  }
});

test('an error thrown while a form loads is named with the line of the Jenkinsfile, on the page and in the terminal', async ({ page }) => {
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
    // A backslash at the line's end joins two lines in Groovy, so the literal's lines are not the module's:
    // the preview names the module's line and no Jenkinsfile line, which could be wrong.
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
    await expect(thrown('JOINED')).toHaveText('The form threw this error at line 3 of its module.');
    await expect.poll(() => [...logged].sort()).toEqual([
      'JOINED: this form could not load: boom joined (line 3 of its module)',
      `Jenkinsfile:${lineOf('noSuchFunction')}: ONE_FILE: this form could not load: root.noSuchFunction is not a function`,
      `Jenkinsfile:${lineOf('boom inline')}: INLINE: this form could not load: boom inline`,
      'forms/bad/form.mjs:3: FOLDER: this form could not load: boom folder',
    ].sort());
    // host.js still shows the message in the form, as on Jenkins.
    await expect(page.getByRole('alert').first()).toContainText('boom inline');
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

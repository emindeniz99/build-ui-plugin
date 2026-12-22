// Accessibility, keyboard use and theme colors of the forms, in a real Jenkins.
// axe checks all this plugin renders: the parameter's wrapper with its notices
// and JSON field (.build-ui), the form in its shadow root, and a build's panels
// (.build-ui-panel). It does not check the Jenkins page around them: core's own
// findings differ between Jenkins lines, and a plugin cannot fix them.
import { test, expect } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { readFileSync } from 'node:fs';
import { pipelineJob, build, lastNumber, waitForBuild, consoleText } from './jenkins.mjs';

const example = (name) => readFileSync(new URL(`../../examples/${name}`, import.meta.url), 'utf8');

async function axe(page) {
  const { violations } = await new AxeBuilder({ page }).include('.build-ui, .build-ui-panel').analyze();
  return violations.map((v) => `${v.id}: ${v.help} (${v.nodes.map((n) => n.target.join(' ')).join(', ')})`);
}

test.describe('accessibility', () => {
  test('the reference form has no axe violations, conditional field shown', async ({ page, request }) => {
    await pipelineJob(request, 'a11y-reference', example('reference.Jenkinsfile'));
    await build(request, 'a11y-reference');
    await page.goto('job/a11y-reference/build?delay=0sec');
    await page.locator('input[name="deploy"]').check();
    await expect(page.locator('select[name="env"]')).toBeVisible();
    expect(await axe(page)).toEqual([]);
  });

  test('the parallel-envs form has no axe violations', async ({ page, request }) => {
    await pipelineJob(request, 'a11y-parallel', example('parallel-envs.Jenkinsfile'));
    await build(request, 'a11y-parallel');
    await page.goto('job/a11y-parallel/build?delay=0sec');
    await expect(page.locator('[data-env="env-1"]')).toBeVisible();
    expect(await axe(page)).toEqual([]);
  });

  test('the deploy console has no axe violations, production note and canary slider shown', async ({ page, request }) => {
    await pipelineJob(request, 'a11y-console', example('deploy-console.Jenkinsfile'));
    await build(request, 'a11y-console');
    await page.goto('job/a11y-console/build?delay=0sec');
    await page.locator('label[data-env="prod"]').click();
    await page.locator('label[data-strategy="canary"]').click();
    await expect(page.locator('.note')).toBeVisible();
    await expect(page.locator('input[name="canaryPercent"]')).toBeVisible();
    expect(await axe(page)).toEqual([]);
  });

  test('a form that comes back after a refused submit, with the reason above it, has no axe violations', async ({ page, request }) => {
    await pipelineJob(request, 'a11y-refused', `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', runtime: 'none', defaultJson: '{"name":"start"}',
          schema: '{"type":"object","properties":{"name":{"type":"string","maxLength":5}}}',
          module: '''export default function mount({ root, ui }) {
            root.innerHTML = '<label>Name <input></label>'
            const input = root.querySelector('input')
            input.value = ui.value.name
            input.addEventListener('input', () => ui.setValue({ name: input.value }))
          }''') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, 'a11y-refused');
    await page.goto('job/a11y-refused/build?delay=0sec');
    const input = page.locator('.build-ui-root').getByLabel('Name');
    await input.fill('far too long');
    // The first press only shows what is wrong (check.spec.mjs); the second one sends the value all the same.
    await page.getByRole('button', { name: 'Build', exact: true }).click();
    await expect(page.locator('.build-ui-error')).toBeFocused();
    const [answer] = await Promise.all([
      page.waitForResponse((r) => r.request().method() === 'POST' && r.url().includes('/job/a11y-refused/build')),
      // The answer arrives before its page is shown; going back in between fails (seen in Chromium).
      page.waitForEvent('framenavigated', (frame) => frame === page.mainFrame()),
      page.getByRole('button', { name: 'Build', exact: true }).click(),
    ]);
    expect(answer.status()).toBe(400);
    await page.waitForLoadState();
    await page.goBack();
    await expect(input).toHaveValue('far too long');
    await expect(page.locator('.build-ui-refused')).toBeVisible();
    expect(await axe(page)).toEqual([]);
  });

  test('dependent choices work from the keyboard, say what they cleared, and stay accessible', async ({ page, request }) => {
    await pipelineJob(request, 'a11y-cascade', example('cascade.Jenkinsfile'));
    await build(request, 'a11y-cascade');
    await page.goto('job/a11y-cascade/build?delay=0sec');
    const cluster = page.getByRole('combobox', { name: 'Cluster', exact: true });
    // The live region is there before it has anything to say, or a screen reader would not speak it.
    const note = page.locator(`#${await cluster.getAttribute('aria-describedby')}`);
    await expect(note).toHaveRole('status');
    await expect(note).toHaveText('');
    await page.getByRole('combobox', { name: 'Environment', exact: true }).focus();
    await page.keyboard.type('Prod');
    await expect(note).toHaveText('\u201cShared development cluster\u201d is not one of these choices, so it was cleared.');
    expect(await axe(page)).toEqual([]);
    // The focus stays on the field the person changed; the next Tab reaches the select that needs an answer.
    await page.keyboard.press('Tab');
    await expect(cluster).toBeFocused();
    // One word: the space key opens the list in WebKit, also while a person types a label.
    await page.keyboard.type('Europe');
    await expect(cluster).toHaveValue('prod-eu-1');
    await expect(note).toHaveText('');
  });

  test('a list that cannot be read leaves a labelled text field and says why', async ({ page, request }) => {
    // A job with no checkout has no refs to list.
    await pipelineJob(request, 'a11y-refs', `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', schema: '{"type":"object","properties":{"ref":{"type":"string","title":"Ref","x-git-ref":"branch"}}}') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, 'a11y-refs');
    await page.goto('job/a11y-refs/build?delay=0sec');
    const input = page.getByRole('textbox', { name: 'Ref', exact: true });
    await expect(input).toHaveAccessibleDescription(/^The choices could not be loaded, so type a value\. /);
    expect(await axe(page)).toEqual([]);
    await input.focus();
    await page.keyboard.press('Tab');
    await expect(page.getByRole('button', { name: 'Try again to load Ref' })).toBeFocused();
  });

  test('the schema-form runtime produces an accessible form', async ({ page, request }) => {
    await pipelineJob(request, 'a11y-schema', `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', runtime: 'schema-form',
          defaultJson: '{"deploy":true,"branch":"main","replicas":2,"env":"dev","services":["api"],"frontend":{"version":"1"}}', schema: '''{
          "type": "object", "required": ["branch", "replicas", "deploy", "env", "services", "frontend"], "properties": {
            "branch": { "type": "string", "title": "Branch", "description": "Git branch to build" },
            "replicas": { "type": "integer", "title": "Replicas" },
            "deploy": { "type": "boolean", "title": "Deploy" },
            "env": { "enum": ["dev", "prod"], "title": "Environment", "x-show-if": { "deploy": true } },
            "services": { "type": "array", "title": "Services", "items": { "enum": ["api", "web"] } },
            "frontend": { "type": "object", "title": "Frontend", "required": ["version"],
              "properties": { "version": { "type": "string", "title": "Version" } } },
            "backend": { "type": "object", "title": "Backend", "properties": { "version": { "type": "string", "title": "Version" } } } } }''') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, 'a11y-schema');
    await page.goto('job/a11y-schema/build?delay=0sec');
    await expect(page.getByLabel('Environment')).toBeVisible();
    // Two nested objects share the key "version": each label must name its own field.
    await expect(page.getByLabel('Version')).toHaveCount(2);

    // Properties in "required" say so after the label and in the input's state; the word itself is for
    // the eye, so the field's name stays its title and a screen reader says "required" once.
    for (const [role, name] of [['textbox', 'Branch'], ['spinbutton', 'Replicas'], ['combobox', 'Environment']]) {
      const field = page.getByRole(role, { name, exact: true });
      await expect(field).toHaveJSProperty('required', true);
      await expect(field).toHaveAttribute('aria-required', 'true');
      await expect(page.locator('label[for]').filter({ hasText: name })).toHaveText(`${name} (required)`);
    }
    // A boolean is never marked: its box always sends true or false.
    await expect(page.getByLabel('Deploy')).toHaveJSProperty('required', false);
    await expect(page.getByLabel('Deploy')).not.toHaveAttribute('aria-required');
    await expect(page.locator('label').filter({ hasText: 'Deploy' })).not.toContainText('(required)');
    // A group says it in its legend only: aria-required is not allowed on a fieldset.
    for (const name of ['Services (required)', 'Frontend (required)']) {
      await expect(page.getByRole('group', { name, exact: true })).not.toHaveAttribute('aria-required');
    }
    await expect(page.getByRole('group', { name: 'Backend', exact: true })).toBeVisible();
    // "required" belongs to its own object: Frontend's version is required, Backend's is not.
    const versions = page.getByRole('textbox', { name: 'Version', exact: true });
    await expect(versions.nth(0)).toHaveJSProperty('required', true);
    await expect(versions.nth(1)).toHaveJSProperty('required', false);
    expect(await axe(page)).toEqual([]);
  });

  test('the alpine3-csp form of docs/reference.md has no axe violations, conditional field shown', async ({ page, request }) => {
    const reference = readFileSync(new URL('../../docs/reference.md', import.meta.url), 'utf8');
    const param = reference.match(/```groovy\n(uiParameter\((?:(?!```)[\s\S])*?alpine3-csp[\s\S]*?)```/)[1];
    await pipelineJob(request, 'a11y-alpine', `pipeline { agent none
      parameters { ${param} }
      stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, 'a11y-alpine');
    await page.goto('job/a11y-alpine/build?delay=0sec');
    await page.locator('input[name="deploy"]').check();
    await expect(page.locator('select[name="env"]')).toBeVisible();
    expect(await axe(page)).toEqual([]);
  });

  test('the error fallback is announced and labelled', async ({ page, request }) => {
    await pipelineJob(request, 'a11y-broken', `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', module: 'export default () => { throw new Error("boom") }') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, 'a11y-broken');
    await page.goto('job/a11y-broken/build?delay=0sec');
    await expect(page.locator('.build-ui-error')).toContainText('boom');
    // The JSON field is now the only way to start the build, so a screen reader must say what it is.
    await expect(page.getByRole('textbox', { name: 'CFG as JSON' })).toBeVisible();
    expect(await axe(page)).toEqual([]);
  });

  test('a form that cannot be read shows its notice and a named JSON field', async ({ page, request }) => {
    // No form code is sent in this state: the page is the notice and the JSON field alone.
    await pipelineJob(request, 'a11y-notice', `
      pipeline { agent none
        parameters { uiParameter(name: 'DEPLOY', formFrom: 'forms/deploy') }
        stages { stage('s') { steps { echo 'ok' } } } }`);
    await build(request, 'a11y-notice');
    await page.goto('job/a11y-notice/build?delay=0sec');
    await expect(page.locator('.build-ui-form-error')).toContainText('This form could not be read');
    await expect(page.getByRole('textbox', { name: 'DEPLOY as JSON' })).toBeVisible();
    expect(await axe(page)).toEqual([]);
  });

  test('panels on a build page have no axe violations, a failed one included', async ({ page, request }) => {
    await pipelineJob(request, 'a11y-panel', `
      uiPanel title: 'Deploy summary', data: '{"env":"staging"}',
        module: 'export default function mount({ root, ui }) { const p = document.createElement("p"); p.textContent = ui.value.env; root.append(p) }'
      uiPanel title: 'Broken', data: '{"a":1}', module: 'export default function mount() { throw new Error("boom") }'`);
    const n = await build(request, 'a11y-panel');
    await page.goto(`job/a11y-panel/${n}/`);
    await expect(page.locator('.build-ui-container p')).toHaveText('staging');
    await expect(page.locator('.build-ui-error')).toContainText('boom');
    // A failed panel shows its data as text, and that block needs a name as well.
    await expect(page.getByRole('group', { name: 'Broken as JSON' })).toBeVisible();
    expect(await axe(page)).toEqual([]);
  });
});

test('the reference form can be filled and submitted with the keyboard only', async ({ page, request }) => {
  await pipelineJob(request, 'keyboard', example('reference.Jenkinsfile'));
  await build(request, 'keyboard');
  await page.goto('job/keyboard/build?delay=0sec');
  await page.locator('input[name="branch"]').focus();
  await page.keyboard.press('ControlOrMeta+a');
  await page.keyboard.type('kb/branch');
  await page.keyboard.press('Tab'); // api
  await page.keyboard.press('Tab'); // worker
  await page.keyboard.press('Space');
  await page.keyboard.press('Tab'); // web
  await page.keyboard.press('Tab'); // deploy
  await page.keyboard.press('Space');
  // A person sees the environment field appear before tabbing to it; so does the test.
  await expect(page.locator('select[name="env"]')).toBeVisible();
  await page.keyboard.press('Tab'); // environment select
  await expect(page.locator('select[name="env"]')).toBeFocused();
  await page.keyboard.press('ArrowDown'); // dev -> staging
  await expect(page.locator('select[name="env"]')).toHaveValue('staging');

  const next = (await lastNumber(request, 'keyboard')) + 1;
  await page.getByRole('button', { name: 'Build', exact: true }).focus();
  await page.keyboard.press('Enter');
  await waitForBuild(request, 'keyboard', next);
  expect(await consoleText(request, 'keyboard', next))
    .toContain('BUILD_CONFIG={"branch":"kb/branch","services":["api","worker"],"deploy":true,"env":"staging"}');
});

test('a field that takes focus in a long form is never under Jenkins\'s sticky Build bar', async ({ page, request }) => {
  // A keyboard user must see the field they type into (WCAG 2.2, 2.4.11 Focus Not Obscured).
  // The browser counts a field behind the bar as visible and does not scroll, unless the field asks for room.
  const fields = 30;
  const properties = Object.fromEntries(Array.from({ length: fields }, (_, i) => [`f${i + 1}`, { type: 'string', title: `Field ${i + 1}` }]));
  await pipelineJob(request, 'focus-long', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'schema-form', schema: '${JSON.stringify({ type: 'object', properties })}') }
      stages { stage('s') { steps { echo 'ok' } } } }`);
  await build(request, 'focus-long');
  await page.goto('job/focus-long/build?delay=0sec');
  await page.getByLabel('Field 1', { exact: true }).focus();
  const covered = [];
  for (let i = 1; i <= fields; i++) {
    await expect(page.getByLabel(`Field ${i}`, { exact: true })).toBeFocused();
    // Seen: a hit test at the field's top and bottom edge lands on the form, not on something over it.
    const seen = await page.locator('.build-ui-root').evaluate((host) => {
      const r = host.shadowRoot.activeElement.getBoundingClientRect();
      return [r.top + 2, r.bottom - 2].every((y) => document.elementFromPoint(r.left + r.width / 2, y) === host);
    });
    if (!seen) covered.push(`Field ${i}`);
    await page.keyboard.press('Tab');
  }
  expect(covered).toEqual([]);
});

test('keyboard focus stays visible in forced-colours mode', async ({ page, request }) => {
  // Windows High Contrast drops box-shadow, which is how jenkins-look.css draws focus. With no
  // outline either, a keyboard user in that mode cannot tell which field or button has focus.
  await pipelineJob(request, 'forced-colors', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'none', module: \'\'\'export default function mount({ root }) {
        root.innerHTML = '<label>Name <input name="name"></label> <button type="button">Go</button>'
      }\'\'\') }
      stages { stage('s') { steps { echo 'ok' } } } }`);
  await build(request, 'forced-colors');
  await page.emulateMedia({ forcedColors: 'active' });
  await page.goto('job/forced-colors/build?delay=0sec');
  const field = page.locator('.build-ui-root input[name="name"]');
  await expect(field).toBeVisible();
  test.skip(!(await page.evaluate(() => matchMedia('(forced-colors: active)').matches)), 'this browser does not emulate forced colours');
  await field.focus();
  await expect(field).toHaveCSS('outline-style', 'solid');
  await expect(field).toHaveCSS('outline-width', '2px');
  // Tab, so the button has focus from the keyboard: a click shows no ring, as in Jenkins.
  await page.keyboard.press('Tab');
  const button = page.locator('.build-ui-root button');
  await expect(button).toBeFocused();
  await expect(button).toHaveCSS('outline-style', 'solid');
  await expect(button).toHaveCSS('outline-width', '2px');
});

test('forms follow the Jenkins theme colors, so a dark theme stays readable', async ({ page, request }) => {
  await pipelineJob(request, 'theme', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'schema-form', schema: '{"type":"object","properties":{"name":{"type":"string","title":"Name"}}}') }
      stages { stage('s') { steps { echo 'ok' } } } }`);
  await build(request, 'theme');
  await page.goto('job/theme/build?delay=0sec');
  await expect(page.getByLabel('Name')).toBeVisible();
  // What a dark theme does: redefine Jenkins's color variables on the page.
  await page.evaluate(() => {
    document.documentElement.style.setProperty('--text-color', 'rgb(230, 230, 230)');
    document.body.style.color = 'var(--text-color)';
  });
  const color = await page.locator('.build-ui-root').evaluate((el) => {
    const label = el.shadowRoot.querySelector('label');
    return getComputedStyle(label).color;
  });
  expect(color).toBe('rgb(230, 230, 230)');
});

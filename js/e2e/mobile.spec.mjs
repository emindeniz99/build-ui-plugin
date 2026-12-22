// The main ways through a form on a phone and a tablet, in the device
// projects of playwright.config.mjs: Playwright's WebKit as an iPhone and an
// iPad, and Chromium as an Android phone, each with its screen size, pixel
// density and touch events, and taps instead of clicks. An emulated device is
// not the device: Playwright's WebKit is not Safari, and the on-screen
// keyboard, iOS's own select and its zoom into a small field are not there.
import { test, expect } from '@playwright/test';
import { readFileSync } from 'node:fs';
import AxeBuilder from '@axe-core/playwright';
import { pipelineJob, build, lastNumber, waitForBuild, consoleText, watch } from './jenkins.mjs';

const example = (name) => readFileSync(new URL(`../../examples/${name}`, import.meta.url), 'utf8');

/** Taps Build and returns the build's log. */
async function tapBuild(page, request, job) {
  const next = (await lastNumber(request, job)) + 1;
  await page.getByRole('button', { name: 'Build', exact: true }).tap();
  await waitForBuild(request, job, next);
  return consoleText(request, job, next);
}

/** What of the forms and panels lies outside the screen's width, where nobody sees it without scrolling sideways. */
const offScreen = (page) => page.evaluate(() => {
  const width = document.documentElement.clientWidth;
  return [...document.querySelectorAll('.build-ui-root')].flatMap((host) => [host, ...host.shadowRoot.querySelectorAll('*')])
    .filter((el) => { const r = el.getBoundingClientRect(); return r.width > 0 && (r.right > width + 0.5 || r.left < -0.5); })
    .map((el) => `${el.localName}.${el.getAttribute('class') ?? ''}`);
});

/** Controls too small or too close together to hit with a finger (WCAG 2.2, 2.5.8: 24 by 24 px). */
async function smallTargets(page) {
  const { violations } = await new AxeBuilder({ page }).include('.build-ui').withRules(['target-size']).analyze();
  return violations.flatMap((v) => v.nodes.map((n) => n.target.join(' ')));
}

test('the deploy console fits the screen, takes taps, and its value reaches the build', async ({ page, request }) => {
  await pipelineJob(request, 'mobile-console', example('deploy-console.Jenkinsfile'));
  await build(request, 'mobile-console');
  const problems = await watch(page);
  await page.goto('job/mobile-console/build?delay=0sec');
  await page.locator('label[data-env="prod"]').tap();
  await page.locator('label[data-strategy="canary"]').tap();
  await expect(page.locator('input[name="canaryPercent"]')).toBeVisible();
  expect(await offScreen(page)).toEqual([]);
  expect(await smallTargets(page)).toEqual([]);
  const log = await tapBuild(page, request, 'mobile-console');
  expect(log).toContain('"env":"prod"');
  expect(problems, problems.join('\n')).toEqual([]);
});

test('a form drawn from its schema fits the screen, and its value reaches the build', async ({ page, request }) => {
  await pipelineJob(request, 'mobile-schema', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', defaultJson: '{"service":"api","replicas":1}', schema: '''{
        "type": "object", "required": ["service"], "properties": {
          "service": { "type": "string", "title": "Service", "maxLength": 12 },
          "env": { "title": "Environment", "enum": ["dev", "staging", "prod"] },
          "replicas": { "type": "integer", "title": "Replicas", "minimum": 1, "maximum": 5 },
          "dryRun": { "type": "boolean", "title": "Dry run" } } }''') }
      stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  await build(request, 'mobile-schema');
  await page.goto('job/mobile-schema/build?delay=0sec');
  await page.getByLabel('Environment').selectOption('staging');
  await page.getByLabel('Dry run').tap();
  expect(await offScreen(page)).toEqual([]);
  expect(await smallTargets(page)).toEqual([]);
  const log = await tapBuild(page, request, 'mobile-schema');
  expect(JSON.parse(log.match(/CFG=(.*)/)[1])).toEqual({ service: 'api', replicas: 1, env: 'staging', dryRun: true });
});

test('a field that takes focus is not under Jenkins\'s sticky Build bar', async ({ page, request }) => {
  await pipelineJob(request, 'mobile-sticky', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'none', module: '''export default function mount({ root, ui }) {
        root.innerHTML = Array.from({ length: 25 }, (_, i) => '<p><label>Field ' + i + ' <input name="f' + i + '"></label></p>').join('')
        root.addEventListener('input', () => ui.setValue({ last: root.querySelector('[name=f24]').value }))
      }''') }
      stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  await build(request, 'mobile-sticky');
  await page.goto('job/mobile-sticky/build?delay=0sec');
  const button = page.getByRole('button', { name: 'Build', exact: true });
  for (const name of ['f12', 'f24']) {
    const field = page.locator(`input[name="${name}"]`);
    await field.focus();
    await expect.poll(async () => {
      const [f, b] = [await field.boundingBox(), await button.boundingBox()];
      return f.y >= 0 && f.y + f.height <= b.y;
    }, `${name} is off the screen or under the Build bar`).toBe(true);
  }
  await page.locator('input[name="f24"]').fill('typed');
  expect(await tapBuild(page, request, 'mobile-sticky')).toContain('CFG={"last":"typed"}');
});

for (const sandbox of [false, true]) {
  test(`the host alone scrolls a focused field clear of the Build bar, ${sandbox ? 'in a sandbox frame' : 'in the page'}`, async ({ page, request }) => {
    const name = `mobile-clear-${sandbox}`;
    await pipelineJob(request, name, `
      pipeline { agent none
        parameters { uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none', module: '''export default function mount({ root }) {
          root.innerHTML = Array.from({ length: 40 }, (_, i) => '<p><label>Field ' + i + ' <input></label></p>').join('')
        }''') }
        stages { stage('s') { steps { echo 'x' } } } }`);
    await build(request, name);
    // On this screen the form starts below the window and the bar moves; on the Pixel 7 and the iPad it does not.
    await page.setViewportSize({ width: 393, height: 659 });
    await page.goto(`job/${name}/build?delay=0sec`);
    const field = (sandbox ? page.frameLocator('.build-ui-root iframe') : page.locator('.build-ui-root')).getByLabel('Field 30', { exact: true });
    await expect(field).toBeVisible();
    const top = () => page.locator('#bottom-sticker').evaluate((bar) => bar.getBoundingClientRect().top);
    const before = await top();
    if (sandbox) {
      // The page can learn that the frame has focus only after the frame's message, as here on its first look.
      await page.locator('.build-ui-root').evaluate(({ shadowRoot }) => Object.defineProperty(shadowRoot, 'activeElement',
        { configurable: true, get() { delete shadowRoot.activeElement; return null; } }));
    }
    // Chromium scrolls a focused field into view by itself and would hide a host that scrolls too little.
    await field.evaluate((input) => input.focus({ preventScroll: true }));
    const covered = async () => { const f = await field.boundingBox(); return f.y < 0 || f.y + f.height > await top(); };
    await expect.poll(covered, 'the field is off the screen or under the Build bar').toBe(false);
    expect(before - await top(), 'the bar did not move, so measuring once would do').toBeGreaterThan(16);
  });
}

test('a sandboxed form takes taps inside its frame and fits the screen', async ({ page, request }) => {
  await pipelineJob(request, 'mobile-sandbox', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', sandbox: true, runtime: 'preact11-htm3', module: '''export default function mount({ root, ui, runtime: { html, render } }) {
        const pick = (env) => { ui.setValue({ env }); draw(env) }
        const draw = (env) => render(html\`<p>Deploys to \${env}</p>\${["dev", "staging", "production"].map((name) =>
          html\`<button type="button" onClick=\${() => pick(name)}>\${name}</button> \`)}\`, root)
        pick('dev')
      }''') }
      stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  await build(request, 'mobile-sandbox');
  await page.goto('job/mobile-sandbox/build?delay=0sec');
  const frame = page.frameLocator('.build-ui-root iframe');
  // The frame starts behind the Build bar on a small phone. WebKit counts it as in view, so scroll as a person does.
  await expect(frame.getByRole('button', { name: 'production' })).toBeVisible();
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
  await frame.getByRole('button', { name: 'production' }).tap();
  await expect(frame.getByText('Deploys to production')).toBeVisible();
  expect(await offScreen(page)).toEqual([]);
  expect(await frame.locator('html').evaluate((html) => html.scrollWidth - html.clientWidth), 'the frame scrolls sideways').toBe(0);
  expect(await tapBuild(page, request, 'mobile-sandbox')).toContain('CFG={"env":"production"}');
});

test('a panel on a build\'s page fits the screen', async ({ page, request }) => {
  await pipelineJob(request, 'mobile-panel', `uiPanel title: 'Versions', runtime: 'none', data: '{"api":"2026.12.22-rc.1+build.1234"}',
    module: '''export default function mount({ root, ui }) {
      root.innerHTML = '<table><tr><th>Service</th><th>Version</th></tr><tr><td>api</td><td></td></tr></table>'
      root.querySelector('td:last-child').textContent = ui.value.api
    }'''`);
  const number = await build(request, 'mobile-panel');
  await page.goto(`job/mobile-panel/${number}/`);
  await expect(page.locator('.build-ui-root').getByText('2026.12.22-rc.1')).toBeVisible();
  expect(await offScreen(page)).toEqual([]);
});

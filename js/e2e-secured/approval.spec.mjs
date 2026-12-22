// Approval of form code: with it on, code a Jenkinsfile author wrote reaches
// nobody's browser until an administrator approved that exact code.
// FormApprovalTest reads the page Jenkins renders; here a signed-in browser
// shows what it was sent.
import { pipelineJob, build, groovy, waitForBuild, consoleText } from '../e2e/jenkins.mjs';
import { test, expect, run, keyOf, formJob, requireApproval, received } from './secured.mjs';

const NOTICE = 'waits for approval by an administrator';
/** A module that shows `text`; `text` is unique per run, so no earlier approval covers it. */
const shows = (text) => `export default function mount({ root }) { root.textContent = "${text}" }`;
/** The URLs that serve a form's module, HTML or CSS: a content key, and a sandboxed frame's module. */
const FORM_CODE = /\/build-ui\/[0-9a-f]{64}\.|\/build-ui-sandbox\/module\//;

test.beforeEach(async ({ admin }) => requireApproval(admin, true));
test.afterEach(async ({ admin }) => requireApproval(admin, false));

/** Opens the job's form and checks that the page holds the notice and the JSON field, and that no response carried `text` or form code. */
async function expectHeldBack(page, job, text) {
  const got = received(page);
  await page.goto(`job/${job}/build?delay=0sec`);
  await expect(page.locator('.build-ui-pending')).toContainText(NOTICE);
  await expect(page.locator('textarea.build-ui-value')).toBeEditable();
  await page.waitForLoadState('networkidle');
  expect(got.urls.filter((url) => FORM_CODE.test(url)), 'the browser must not ask for unapproved form code').toEqual([]);
  expect((await got.bodies()).filter((body) => body.includes(text)).length, 'no response may carry unapproved code').toBe(0);
}

/** The administrator approves, on the In-process Script Approval page, the pending form whose code holds `text`. */
async function approve(page, text) {
  await page.goto('manage/scriptApproval/');
  const pending = page.locator('.pending-script', { hasText: text });
  await expect(pending.locator('.ps-context')).toContainText('Build UI form script');
  const saved = page.waitForResponse((response) => response.url().endsWith('/approveScript'));
  await pending.locator('button.approve').click();
  expect((await saved).ok()).toBeTruthy();
}

/** How often the page got `path` over the network: a resource answered from the browser's cache transfers 0 bytes. */
const downloads = (page, path) => page.evaluate((p) => performance.getEntriesByType('resource')
  .filter((e) => new URL(e.name).pathname.endsWith(p) && e.transferSize > 0).length, path);

async function expectRendered(page, job, module, text) {
  const got = received(page);
  await page.goto(`job/${job}/build?delay=0sec`);
  await expect(page.locator('.build-ui-container')).toHaveText(text);
  await expect(page.locator('textarea.build-ui-value')).toBeHidden();
  // keyOf is how the other tests know which URL must stay closed, so it has to be the URL the form really loads.
  // host.js fetches the module and then imports it from the browser's cache (design.md section 2, rule 6): two
  // responses, one download.
  const key = `/build-ui/${keyOf(module)}`;
  expect(got.urls.filter((url) => url.endsWith(key)).length, 'the approved module loads from its content key').toBeGreaterThan(0);
  expect(await downloads(page, key), 'the approved module is downloaded once').toBe(1);
}

test('form code that waits for approval reaches no browser, and its key answers 404 to someone who guesses it', async ({ admin, as }) => {
  const text = `held-${run}`;
  await formJob(admin, 'secured-held', shows(text));
  const dev = await as('dev');
  await expectHeldBack(dev, 'secured-held', text);
  // The key is the hash of the code, so its author knows this URL without loading the form.
  expect((await dev.request.get(`build-ui/${keyOf(shows(text))}`)).status()).toBe(404);
});

test('an administrator who only opens a form approves nothing, and the form runs once they approve it on the approval page', async ({ admin, as }) => {
  // script-security can approve what an administrator saves (both switches, off by default). A form
  // is "saved" by whoever opens it first, so a contributor could push code, send an administrator
  // the link, and the page view would approve the code and run it in the administrator's session.
  const switches = 'org.jenkinsci.plugins.scriptsecurity.scripts.ScriptApproval';
  const before = await groovy(admin, `print ${switches}.ALLOW_ADMIN_APPROVAL_ENABLED + ',' + ${switches}.ADMIN_AUTO_APPROVAL_ENABLED
    ${switches}.ALLOW_ADMIN_APPROVAL_ENABLED = true; ${switches}.ADMIN_AUTO_APPROVAL_ENABLED = true`);
  try {
    const text = `reviewed-${run}`;
    await formJob(admin, 'secured-reviewed', shows(text));
    const administrator = await as('admin');
    await expectHeldBack(administrator, 'secured-reviewed', text);
    const dev = await as('dev');
    await expectHeldBack(dev, 'secured-reviewed', text);

    await approve(administrator, text);
    await expectRendered(dev, 'secured-reviewed', shows(text), text);
  } finally {
    const [allow, auto] = before.split(',');
    await groovy(admin, `${switches}.ALLOW_ADMIN_APPROVAL_ENABLED = ${allow}; ${switches}.ADMIN_AUTO_APPROVAL_ENABLED = ${auto}`);
  }
});

test('an approval covers the exact code only, so a changed module waits again', async ({ admin, as }) => {
  const first = `first-${run}`;
  await formJob(admin, 'secured-changed', shows(first));
  const dev = await as('dev');
  await expectHeldBack(dev, 'secured-changed', first); // the first view puts the code on the pending list
  await approve(await as('admin'), first);
  await expectRendered(dev, 'secured-changed', shows(first), first);

  // The author pushes a change, and a build registers it.
  const second = `second-${run}`;
  await formJob(admin, 'secured-changed', shows(second));
  await expectHeldBack(dev, 'secured-changed', second);
});

test('while code waits, a form with a schema is drawn from it by the plugin, with the JSON field one click away', async ({ admin, as }) => {
  // Someone who starts builds should not have to write JSON because a colleague pushed a change to the form.
  const text = `simpler-${run}`;
  await formJob(admin, 'secured-simpler', shows(text),
    `schema: '{"type":"object","properties":{"env":{"title":"Environment","enum":["dev","prod"]}}}', defaultJson: '{"env":"dev"}',`);
  const dev = await as('dev');
  const got = received(dev);
  await dev.goto('job/secured-simpler/build?delay=0sec');
  await expect(dev.locator('.build-ui-pending')).toContainText(NOTICE);
  await expect(dev.locator('.build-ui-pending')).toContainText('you can use the simpler form below');
  await dev.getByLabel('Environment').selectOption('prod');
  await dev.waitForLoadState('networkidle');
  expect(got.urls.filter((url) => FORM_CODE.test(url)), 'the browser must not ask for unapproved form code').toEqual([]);
  expect((await got.bodies()).filter((body) => body.includes(text)).length, 'no response may carry unapproved code').toBe(0);

  // A schema cannot say everything the form's own code could, so the JSON field stays reachable.
  await dev.getByRole('button', { name: 'Enter the value as JSON instead' }).click();
  const field = dev.locator('textarea.build-ui-value');
  await expect(field).toBeFocused();
  await expect(field).toHaveValue(/"env": "prod"/);
  await expect(dev.getByLabel('Environment')).toHaveCount(0);
  await dev.getByRole('button', { name: 'Build', exact: true }).click();
  await waitForBuild(admin, 'secured-simpler', 2);
  expect(await consoleText(admin, 'secured-simpler', 2)).toContain('CFG={"env":"prod"}');
});

test('markup in a schema stays text in the simpler form: none of it runs or becomes an element', async ({ admin, as }) => {
  // Nobody approves a schema, and this form is drawn before an administrator has read anything. So what an
  // author writes in a title, a description, an enum value or a property name must reach the page as text.
  // Taken as HTML, the image would fail to load and run its handler.
  const markup = '<img src=x onerror=window.buildUiRan=1>';
  const schema = JSON.stringify({
    type: 'object',
    properties: {
      [markup]: { type: 'string' },
      env: { title: `${markup} title`, description: `${markup} description`, enum: ['dev', markup] },
    },
  });
  await formJob(admin, 'secured-markup', shows(`markup-${run}`), `schema: '${schema}',`);
  const dev = await as('dev');
  await dev.goto('job/secured-markup/build?delay=0sec');
  const form = dev.locator('.build-ui-root');
  await expect(form.getByLabel(markup, { exact: true }), 'the property name labels its field').toBeVisible();
  await expect(form.getByText(`${markup} description`, { exact: true })).toBeVisible();
  await form.getByLabel(`${markup} title`).selectOption(markup);
  await expect.poll(() => dev.locator('textarea.build-ui-value').inputValue()).toContain(`"env": "${markup}"`);
  await expect(form.locator('img')).toHaveCount(0);
  expect(await dev.evaluate(() => window.buildUiRan), 'the handler must not have run').toBeUndefined();
});

test('a form that asks a provider for choices asks nothing until an administrator approved the query, code or no code', async ({ admin, as }) => {
  // The query runs with the viewer's permissions as soon as the page opens. Here the list shows build numbers, and what
  // Build would send is the result: an author can point the label and the value at different parts of an answer.
  // The job's name puts `run` into the query: an earlier run's approval would cover the same query.
  const job = `secured-query-${run}`;
  const schema = JSON.stringify({ type: 'object', properties: { run: { type: 'string', title: 'Run',
    'x-enum-from': { query: 'jenkinsRuns', args: { job, limit: 5 }, value: '/result', label: '/displayName' } } } });
  await pipelineJob(admin, job, `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', schema: '${schema}') }
      stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  await build(admin, job);
  await formJob(admin, 'secured-query-code', shows(`query-${run}`), `schema: '${schema}',`);
  const dev = await as('dev');
  const got = received(dev);
  const queries = () => got.urls.filter((url) => url.includes('/build-ui/query/'));
  for (const name of ['secured-query-code', job]) {
    await dev.goto(`job/${name}/build?delay=0sec`);
    await expect(dev.locator('.build-ui-pending')).toContainText('until then. To get the full form');
    await dev.getByRole('textbox', { name: 'Run', exact: true }).fill('typed');
    await expect(dev.locator('textarea.build-ui-value')).toHaveValue(/"run": "typed"/);
    await dev.waitForLoadState('networkidle');
    expect(queries(), name).toEqual([]);
  }
  await approve(await as('admin'), job);
  await dev.goto(`job/${job}/build?delay=0sec`);
  await expect(dev.getByRole('combobox', { name: 'Run', exact: true }).locator('option', { hasText: '#1' })).toHaveAttribute('value', /.+/);
  expect(queries().length).toBeGreaterThan(0);
});

// What the page says when a form does not work: first to the person who starts the build (what happened, what they can
// do now), then, closed, the technical text for whoever maintains the form.
import { test, expect } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { pipelineJob, build, waitForBuild, consoleText } from './jenkins.mjs';

const job = (param) => `pipeline { agent none
  parameters { ${param} }
  stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`;

// The form asks once and gives up on a failure, as many modules do.
const asks = `export default async function mount({ root, ui }) {
  await ui.query('jenkinsRuns', { job: ui.job })
  root.textContent = 'ready'
}`;
// The form prints the error, as every shipped example does.
const prints = `export default async function mount({ root, ui }) {
  try { await ui.query('jenkinsRuns', { job: ui.job }) } catch (e) { root.textContent = 'Could not load the builds: ' + e.message }
}`;
const param = (module, sandbox = false) => `uiParameter(name: 'CFG', sandbox: ${sandbox}, runtime: 'none', defaultJson: '{"a":1}', module: '''${module}''')`;

// Rules for a whole page, which a sandboxed form's frame is not.
const WHOLE_PAGE = ['landmark-one-main', 'page-has-heading-one', 'region'];
const GO_ON = 'You can still go on without the form: edit the value below, which is JSON.';
const box = (page) => page.locator('.build-ui-error');
const alert = (page) => page.getByRole('alert').filter({ hasText: 'could not load' });

for (const sandbox of [false, true]) {
  const where = sandbox ? 'in the sandbox frame' : 'in the page';
  test(`a form that throws tells the person what they can do and keeps the code's words behind Technical details, ${where}`, async ({ page, request }) => {
    const name = `message-throws-${sandbox}`;
    await pipelineJob(request, name, job(param('export default () => { throw new Error("boom <b>x</b>") }', sandbox)));
    await build(request, name);
    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(alert(page)).toHaveText('This form could not load. The form itself has an error. Reload the page once; if that does not help, '
      + `tell whoever maintains this job. ${GO_ON}`);
    const details = box(page).locator('details');
    const pre = details.locator('pre');
    await expect(pre).toBeHidden();
    await details.getByText('Technical details').click();
    // Text, not markup: the message can quote anything.
    await expect(pre).toHaveText('CFG: boom <b>x</b>');
    await expect(pre.locator('b')).toHaveCount(0);
    const { violations } = await new AxeBuilder({ page }).include('.build-ui').disableRules(WHOLE_PAGE).analyze();
    expect(violations.map((v) => v.id)).toEqual([]);
    // What the message promises works.
    await page.getByRole('textbox', { name: 'CFG as JSON' }).fill('{"a":2}');
    await page.getByRole('button', { name: 'Build', exact: true }).click();
    await waitForBuild(request, name, 2);
    expect(await consoleText(request, name, 2)).toContain('CFG={"a":2}');
  });
}

// The answer to a query or a file, and what the person reads.
const answers = [
  ['a login page', { status: 200, contentType: 'text/html', body: '<html>Sign in</html>' }, 'Jenkins refused the request. You may have to sign in again, or you may lack a permission.', 'HTTP 200'],
  ['403', { status: 403, contentType: 'text/html', body: '<html>no</html>' }, 'Jenkins refused the request. You may have to sign in again, or you may lack a permission.', 'HTTP 403'],
  ['404', { status: 404, body: '' }, 'Jenkins did not find what the form asked for. The form may have changed since this page opened.', 'HTTP 404'],
  ['429', { status: 429, body: '' }, 'Jenkins is busy or did not answer in time. Try again in a few seconds.', 'HTTP 429'],
  ['503 with a reason', { status: 503, contentType: 'application/json', body: '{"error":"too many queries at once"}' }, 'too many queries at once.', 'HTTP 503'],
  ['504', { status: 504, body: '' }, 'Jenkins is busy or did not answer in time. Try again in a few seconds.', 'HTTP 504'],
  ['500', { status: 500, contentType: 'text/html', body: '<html>oops</html>' }, 'Jenkins had an error of its own while it answered.', 'HTTP 500'],
  ['no answer', null, 'Jenkins did not answer. Check your connection, then try again.', ''],
];

for (const sandbox of [false, true]) {
  test(`a query that fails is told in the person's words, by what went wrong, ${sandbox ? 'in the sandbox frame' : 'in the page'}`, async ({ page, request }) => {
    const [gives, shows] = [`message-gives-${sandbox}`, `message-shows-${sandbox}`];
    await pipelineJob(request, gives, job(param(asks, sandbox)));
    await build(request, gives);
    await pipelineJob(request, shows, job(param(prints, sandbox)));
    await build(request, shows);
    for (const [what, answer, said, detail] of answers) {
      await page.unrouteAll();
      await page.route('**/build-ui/query/**', (route) => (answer ? route.fulfill(answer) : route.abort()));
      // The form gives up: the page explains.
      await page.goto(`job/${gives}/build?delay=0sec`);
      await expect(alert(page), what).toHaveText(`This form could not load. ${said} Reload the page to try again. ${GO_ON}`);
      await expect(box(page).locator('pre'), what).toContainText('query jenkinsRuns failed');
      await expect(box(page).locator('pre'), what).toContainText(detail);
      // The form prints e.message: it reads as a sentence, without the query's name.
      await page.goto(`job/${shows}/build?delay=0sec`);
      const form = sandbox ? page.frameLocator('.build-ui-root iframe').locator('body') : page.locator('.build-ui-root');
      await expect(form.getByText('Could not load the builds:'), what).toHaveText(`Could not load the builds: ${said.replace('at once.', 'at once')}`);
    }
  });
}

test('a module that does not arrive names its whole URL in the details, and says why it can be', async ({ page, request }) => {
  await pipelineJob(request, 'message-module', job(param('export default ({ root }) => { root.textContent = "ready" }')));
  await build(request, 'message-module');
  for (const [status, said] of [[404, 'Jenkins did not find what the form asked for.'], [502, 'Jenkins is busy or did not answer in time.']]) {
    await page.unrouteAll();
    await page.route('**/build-ui/*.mjs', (route) => route.fulfill({ status, body: '' }));
    await page.goto('job/message-module/build?delay=0sec');
    await expect(alert(page)).toContainText(said);
    await expect(box(page).locator('pre')).toContainText(new RegExp(`could not load /jenkins/build-ui/\\S+\\.mjs: HTTP ${status}`));
  }
});

test('a sandbox frame whose script a proxy refuses says so within seconds and names the URL', async ({ page, request }) => {
  // The frame has no session, so a login proxy in front of Jenkins can refuse the boot script although the page loads.
  // The page said only "the sandboxed form did not start within 30 s", after 30 s.
  await pipelineJob(request, 'message-frame', job(param('export default ({ root }) => { root.textContent = "ready" }', true)));
  await build(request, 'message-frame');
  await page.route('**/build-ui-sandbox/boot.js', (route) => route.fulfill({ status: 401, body: 'sign in' }));
  // Playwright does not see a new frame's first request, so the frame's own copy of that URL points at nothing.
  await page.route('**/build-ui/frame?**', async (route) => {
    const response = await route.fetch();
    await route.fulfill({ response, body: (await response.text()).replace('/boot.js', '/refused.js') });
  });
  await page.goto('job/message-frame/build?delay=0sec');
  await expect(alert(page)).toContainText('A part of the form did not arrive.', { timeout: 10_000 });
  await expect(box(page).locator('pre')).toContainText('could not load /jenkins/build-ui-sandbox/boot.js: HTTP 401');
  await expect(box(page).locator('pre')).toContainText('a proxy in front of Jenkins must let it through');
  await expect(page.getByRole('textbox', { name: 'CFG as JSON' })).toBeVisible();
});

test('a runtime the sandbox frame cannot load is named by its URL', async ({ page, request }) => {
  await pipelineJob(request, 'message-runtime', job(param('export default () => {}', true).replace("runtime: 'none'", "runtime: 'preact11-htm3'")));
  await build(request, 'message-runtime');
  await page.route('**/build-ui-sandbox/runtimes/*', (route) => route.abort());
  await page.goto('job/message-runtime/build?delay=0sec');
  await expect(box(page).locator('pre')).toContainText(/could not load \S+\/build-ui-sandbox\/runtimes\/preact11-htm3\.js/);
});

test('when loading fails after the JSON button was offered, the button goes and focus moves to the field it led to', async ({ page, request }) => {
  await pipelineJob(request, 'message-late', job(param('export default ({ root }) => { root.textContent = "ready" }')));
  await build(request, 'message-late');
  let fail;
  const gate = new Promise((resolve) => { fail = resolve; });
  await page.route('**/build-ui/*.mjs', async (route) => { await gate; await route.fulfill({ status: 500, body: '' }); });
  await page.goto('job/message-late/build?delay=0sec', { waitUntil: 'domcontentloaded' });
  const asJson = page.getByRole('button', { name: 'Enter the value as JSON instead' });
  await expect(asJson).toBeVisible({ timeout: 10_000 });
  await asJson.focus();
  fail();
  await expect(alert(page)).toBeVisible();
  await expect(asJson).toHaveCount(0);
  await expect(page.getByRole('textbox', { name: 'CFG as JSON' })).toBeFocused();
});

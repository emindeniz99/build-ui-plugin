// Build and an input step's Proceed ask the controller about the values before the page goes away (POST /build-ui/check).
// The answer only informs: whatever goes wrong with the question, and a second press, the submit runs and decides.
import { test, expect } from '@playwright/test';
import AxeBuilder from '@axe-core/playwright';
import { pipelineJob, build, lastNumber, waitForBuild, consoleText } from './jenkins.mjs';

const param = (sandbox = false, name = 'CFG') => `uiParameter(name: '${name}', sandbox: ${sandbox}, runtime: 'none', defaultJson: '{"name":"start"}',
  schema: '{"type":"object","properties":{"name":{"type":"string","maxLength":5}}}',
  module: '''export default function mount({ root, ui }) {
    root.innerHTML = '<label>Name of ${name} <input></label>'
    const input = root.querySelector('input')
    input.value = ui.value.name
    input.addEventListener('input', () => ui.setValue({ name: input.value }))
  }''')`;
const job = (...params) => `pipeline { agent none
  parameters { ${params.join('\n')} }
  stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`;

// Rules for a whole page, which a sandboxed form's frame is not.
const WHOLE_PAGE = ['landmark-one-main', 'page-has-heading-one', 'region'];
const REASON = '/name: must have at most 5 characters';
const press = (page, name = 'Build') => page.getByRole('button', { name, exact: true }).click();
const box = (page) => page.locator('.build-ui-error');

/** Presses the button and waits for the submit's answer and its page, as host.spec.mjs explains. */
async function submitted(page, url, name) {
  const [answer] = await Promise.all([
    page.waitForResponse((r) => r.request().method() === 'POST' && url.test(r.url())),
    page.waitForEvent('framenavigated', (frame) => frame === page.mainFrame()),
    press(page, name),
  ]);
  await page.waitForLoadState();
  return answer.status();
}

for (const sandbox of [false, true]) {
  test(`Build says what is wrong with a value and stays on the page, ${sandbox ? 'in the sandbox frame' : 'in the page'}`, async ({ page, request }) => {
    const name = `check-${sandbox}`;
    await pipelineJob(request, name, job(param(sandbox)));
    await build(request, name);
    const posts = [];
    page.on('request', (r) => { if (r.method() === 'POST' && r.url().includes(`/job/${name}/build`)) posts.push(r.url()); });
    await page.goto(`job/${name}/build?delay=0sec`);
    const input = (sandbox ? page.frameLocator('.build-ui-root iframe') : page.locator('.build-ui-root')).getByLabel('Name');
    await input.fill('far too long');
    await press(page);
    await expect(page.getByRole('alert')).toContainText('Jenkins would refuse this value, so it was not sent. Correct it, then try again.');
    await expect(box(page).getByRole('listitem')).toHaveText([REASON]);
    // Focus goes to the message, which is in view, so whoever pressed Build with the keyboard reads it.
    await expect(box(page)).toBeFocused();
    await expect(box(page)).toBeInViewport({ ratio: 1 });
    expect(posts).toEqual([]);
    await expect(input).toHaveValue('far too long');
    const { violations } = await new AxeBuilder({ page }).include('.build-ui').disableRules(WHOLE_PAGE).analyze();
    expect(violations.map((v) => v.id)).toEqual([]);

    await input.fill('ok');
    expect(await submitted(page, new RegExp(`/job/${name}/build`))).toBeLessThan(400);
    await waitForBuild(request, name, 2);
    expect(await consoleText(request, name, 2)).toContain('CFG={"name":"ok"}');
    expect(posts).toHaveLength(1);
  });
}

for (const sandbox of [false, true]) {
  test(`once the value changes, the reasons Build gave are marked as old, politely and without asking Jenkins, ${sandbox ? 'in the sandbox frame' : 'in the page'}`, async ({ page, request }) => {
    // "Jenkins would refuse this value" stood under a value that was already right. The reasons stay: there can be several to correct.
    const name = `check-changed-${sandbox}`;
    await pipelineJob(request, name, job(param(sandbox)));
    await build(request, name);
    let checks = 0;
    page.on('request', (r) => { if (r.url().endsWith('/build-ui/check')) checks++; });
    await page.goto(`job/${name}/build?delay=0sec`);
    const input = (sandbox ? page.frameLocator('.build-ui-root iframe') : page.locator('.build-ui-root')).getByLabel('Name');
    await input.fill('far too long');
    await press(page);
    await expect(page.getByRole('alert')).toContainText('Jenkins would refuse this value');
    // A form may set the value it has again, for example when it draws itself.
    await input.dispatchEvent('input');
    await expect(page.getByRole('alert')).toContainText('Jenkins would refuse this value');

    // A live region is read when its text changes, so it has to be there before.
    await expect(box(page).locator('[role="status"]')).toBeEmpty();
    await input.pressSequentially('!');
    await expect(box(page).getByRole('status')).toHaveText('The value has changed since Jenkins checked it, and it is checked again when you send it. The reasons given before:');
    await expect(page.getByRole('alert')).toHaveCount(0);
    await expect(box(page).getByRole('listitem')).toHaveText([REASON]);
    await expect(input).toBeFocused();
    const { violations } = await new AxeBuilder({ page }).include('.build-ui').disableRules(WHOLE_PAGE).analyze();
    expect(violations.map((v) => v.id)).toEqual([]);

    // Back at the refused value it asks again, as the message says.
    await input.press('Backspace');
    expect(checks).toBe(1);
    await press(page);
    await expect(page.getByRole('alert')).toContainText('Jenkins would refuse this value');
    await expect(box(page)).toHaveCount(1);
    expect(checks).toBe(2);
    await input.fill('ok');
    expect(await submitted(page, new RegExp(`/job/${name}/build`))).toBeLessThan(400);
    await waitForBuild(request, name, 2);
    expect(await consoleText(request, name, 2)).toContain('CFG={"name":"ok"}');
  });
}

test('pressing Build again on the same value sends it, and the submit\'s own check decides', async ({ page, request }) => {
  // The controller is the judge: a check that is wrong must not lock anyone out.
  await pipelineJob(request, 'check-again', job(param()));
  await build(request, 'check-again');
  await page.route('**/build-ui/check', (route) => route.fulfill({ json: { errors: ['/name: wrong for no reason'] } }));
  await page.goto('job/check-again/build?delay=0sec');
  await press(page);
  await expect(box(page)).toContainText('wrong for no reason');
  expect(await submitted(page, /\/job\/check-again\/build/)).toBeLessThan(400);
  await waitForBuild(request, 'check-again', 2);
});

test('a check that fails in any way does not hold the submit', async ({ page, request }) => {
  await pipelineJob(request, 'check-fails', job(param()));
  let n = await build(request, 'check-fails');
  const failures = {
    'no answer': (route) => route.abort(),
    403: (route) => route.fulfill({ status: 403, json: { error: 'no' } }),
    'a login page': (route) => route.fulfill({ status: 200, contentType: 'text/html', body: '<html>Sign in</html>' }),
    'another shape': (route) => route.fulfill({ json: { errors: 'yes' } }),
    'null': (route) => route.fulfill({ json: null }),
    'an answer that never comes': () => {},
  };
  for (const [what, failure] of Object.entries(failures)) {
    await page.unrouteAll();
    await page.route('**/build-ui/check', failure);
    await page.goto('job/check-fails/build?delay=0sec');
    await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
    expect(await submitted(page, /\/job\/check-fails\/build/), what).toBeLessThan(400);
    await waitForBuild(request, 'check-fails', ++n);
  }
});

test('a value that is not checked goes to the submit', async ({ page, request }) => {
  await pipelineJob(request, 'check-none', job(param()));
  await build(request, 'check-none');
  let checks = 0;
  page.on('request', (r) => { if (r.url().endsWith('/build-ui/check')) checks++; });
  const open = async () => {
    await page.goto('job/check-none/build?delay=0sec');
    await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
  };
  // Core's dialog of the "New job page" experiment draws the form without its job.
  await open();
  await page.locator('.build-ui-root').evaluate((el) => { el.dataset.job = ''; });
  expect(await submitted(page, /\/job\/check-none\/build/), 'no job').toBeLessThan(400);
  await waitForBuild(request, 'check-none', 2);
  // Longer than the controller takes: the submit says so.
  await open();
  await page.locator('textarea.build-ui-value').evaluate((el) => { el.value = JSON.stringify({ name: 'x'.repeat(262_144) }); });
  expect(await submitted(page, /\/job\/check-none\/build/), 'too long').toBe(400);
  expect(checks).toBe(0);
});

test('Build pressed twice while the check runs starts one build', async ({ page, request }) => {
  await pipelineJob(request, 'check-twice', job(param()));
  await build(request, 'check-twice');
  let release;
  const gate = new Promise((resolve) => { release = resolve; });
  await page.route('**/build-ui/check', async (route) => { await gate; await route.continue(); });
  await page.goto('job/check-twice/build?delay=0sec');
  await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
  await press(page);
  await press(page);
  const left = page.waitForEvent('framenavigated', (frame) => frame === page.mainFrame());
  release();
  await left;
  await waitForBuild(request, 'check-twice', 2);
  await page.waitForTimeout(1000);
  expect(await lastNumber(request, 'check-twice')).toBe(2);
});

/** Counts the POSTs to `url` and answers each as `answer` says. 204 leaves the page where it is, as a download would. */
async function heldPosts(page, url, answer = (route) => route.fulfill({ status: 204 })) {
  const posts = [];
  await page.route(url, async (route) => {
    if (route.request().method() !== 'POST') return route.continue();
    posts.push(route.request().url());
    return answer(route);
  });
  return posts;
}

test('Build pressed again while the page still waits for the submit\'s answer starts no second build', async ({ page, request }) => {
  // The second click of a slow double click comes after the check, and a browser sends the form once more for it:
  // the first POST has reached Jenkins by then, so both start a build.
  await pipelineJob(request, 'check-gone', job(param()));
  await build(request, 'check-gone');
  await page.goto('job/check-gone/build?delay=0sec');
  await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
  let release;
  const gate = new Promise((resolve) => { release = resolve; });
  const posts = await heldPosts(page, /\/job\/check-gone\/build\b/, async (route) => { await gate; await route.continue(); });
  const button = await page.getByRole('button', { name: 'Build', exact: true }).boundingBox();
  // The mouse and not click(), which waits for a navigation that has begun.
  const click = () => page.mouse.click(button.x + button.width / 2, button.y + button.height / 2);
  await click();
  await expect.poll(() => posts.length).toBe(1);
  await click();
  await page.waitForTimeout(500);
  expect(posts).toHaveLength(1);
  const left = page.waitForEvent('framenavigated', (frame) => frame === page.mainFrame());
  release();
  await left;
  await waitForBuild(request, 'check-gone', 2);
  expect(await lastNumber(request, 'check-gone')).toBe(2);
});

test('after a submit that never left the page, or a page the browser kept for Back, Build works again', async ({ page, request }) => {
  await pipelineJob(request, 'check-stays', job(param()));
  await build(request, 'check-stays');
  await page.goto('job/check-stays/build?delay=0sec');
  await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
  const posts = await heldPosts(page, /\/job\/check-stays\/build\b/);
  await press(page);
  await expect.poll(() => posts.length).toBe(1);
  // Playwright's browsers keep no page for Back, so this is the event a kept page gets when it is left.
  await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })));
  await press(page);
  await expect.poll(() => posts.length).toBe(2);
  await press(page);
  await page.waitForTimeout(500);
  expect(posts).toHaveLength(2);
  await expect(async () => {
    await press(page);
    await expect.poll(() => posts.length, { timeout: 500 }).toBe(3);
  }).toPass({ timeout: 20_000 });
});

test('a submit that another script cancels and sends later is not taken for a second press', async ({ page, request }) => {
  await pipelineJob(request, 'check-cancelled', job(param()));
  await build(request, 'check-cancelled');
  await page.goto('job/check-cancelled/build?delay=0sec');
  await expect(page.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
  const posts = await heldPosts(page, /\/job\/check-cancelled\/build\b/);
  // What a plugin that asks "Are you sure?" does.
  await page.evaluate(() => {
    const form = document.querySelector('.build-ui-root').closest('form');
    form.addEventListener('submit', (e) => { e.preventDefault(); setTimeout(() => form.requestSubmit(e.submitter), 200); }, { once: true });
  });
  await press(page);
  await expect.poll(() => posts.length).toBe(1);
});

test('with two forms each says what is wrong with its own value, and one correction takes one message away', async ({ page, request }) => {
  await pipelineJob(request, 'check-two', job(param(), param(false, 'OTHER')));
  await build(request, 'check-two');
  await page.goto('job/check-two/build?delay=0sec');
  await page.getByLabel('Name of CFG').fill('far too long');
  await page.getByLabel('Name of OTHER').fill('also too long');
  await press(page);
  await expect(box(page)).toHaveCount(2);
  await expect(box(page).first()).toBeFocused();
  await page.getByLabel('Name of CFG').fill('ok');
  await press(page);
  await expect(box(page)).toHaveCount(1);
  await expect(page.locator('.build-ui-root').nth(1).locator('.build-ui-error')).toBeFocused();
});

test('an input step\'s Proceed is checked as well, and its Abort asks nothing', async ({ page, request }) => {
  await pipelineJob(request, 'check-input', `def cfg = input id: 'Go', message: 'Configure', parameters: [${param()}]\necho "INPUT=\${cfg}"`);
  const waiting = async (n) => expect.poll(async () => (await consoleText(request, 'check-input', n)).includes('Input requested'), { timeout: 60_000 }).toBe(true);
  let n = await build(request, 'check-input', { finished: false });
  await waiting(n);
  const checks = [];
  page.on('request', (r) => { if (r.url().endsWith('/build-ui/check')) checks.push(r.url()); });
  await page.goto(`job/check-input/${n}/input/`);
  await page.getByLabel('Name of CFG').fill('far too long');
  await press(page, 'Proceed');
  await expect(box(page).getByRole('listitem')).toHaveText([REASON]);
  await page.getByLabel('Name of CFG').fill('ok');
  expect(await submitted(page, /\/submit$/, 'Proceed')).toBeLessThan(400);
  await waitForBuild(request, 'check-input', n);
  expect(await consoleText(request, 'check-input', n)).toContain('INPUT={"name":"ok"}');
  expect(checks).toHaveLength(2);

  n = await build(request, 'check-input', { finished: false });
  await waiting(n);
  await page.goto(`job/check-input/${n}/input/`);
  await page.getByLabel('Name of CFG').fill('far too long');
  // Proceed twice on the refused value goes out, and here never leaves the page: Abort still has to work at once.
  await press(page, 'Proceed');
  await expect(box(page)).toBeFocused();
  const proceeded = await heldPosts(page, /\/submit$/);
  await press(page, 'Proceed');
  await expect.poll(() => proceeded.length).toBe(1);
  await page.unroute(/\/submit$/);
  await submitted(page, /\/submit$/, 'Abort');
  await waitForBuild(request, 'check-input', n);
  expect(checks).toHaveLength(3);
});

test('core\'s in-page Build dialog shows the errors and posts nothing until the value is right', async ({ page, request }) => {
  // Its own submit listener posts the form with fetch: a held submit must not reach it (host.spec.mjs, "dialog-hold").
  await pipelineJob(request, 'check-dialog', job(param()));
  await build(request, 'check-dialog');
  test.skip((await request.get('job/check-dialog/parametersDefinitionProperty/dialog')).status() === 404,
    'this Jenkins line has no in-page Build dialog');
  const posts = [];
  page.on('request', (r) => { if (r.method() === 'POST' && /\/job\/check-dialog\/build\b/.test(r.url())) posts.push(r.url()); });
  await page.goto('job/check-dialog/');
  await page.evaluate(() => window.dialog.wizard('parametersDefinitionProperty/dialog',
    { minWidth: 'min(550px, 100vw)', preventCloseOnOutsideClick: true }));
  const dialog = page.locator('dialog');
  await dialog.getByLabel('Name of CFG').fill('far too long');
  await dialog.getByRole('button', { name: 'Build', exact: true }).click();
  await expect(box(dialog).getByRole('listitem')).toHaveText([REASON]);
  expect(posts).toEqual([]);
  await dialog.getByLabel('Name of CFG').fill('ok');
  await dialog.getByRole('button', { name: 'Build', exact: true }).click();
  await waitForBuild(request, 'check-dialog', 2);
  expect(await consoleText(request, 'check-dialog', 2)).toContain('CFG={"name":"ok"}');
  expect(posts).toHaveLength(1);
});

test('core\'s in-page Build dialog posts once for two presses, and again after a POST that failed', async ({ page, request }) => {
  await pipelineJob(request, 'check-dialog-twice', job(param()));
  await build(request, 'check-dialog-twice');
  test.skip((await request.get('job/check-dialog-twice/parametersDefinitionProperty/dialog')).status() === 404,
    'this Jenkins line has no in-page Build dialog');
  await page.goto('job/check-dialog-twice/');
  await page.evaluate(() => window.dialog.wizard('parametersDefinitionProperty/dialog',
    { minWidth: 'min(550px, 100vw)', preventCloseOnOutsideClick: true }));
  await expect(page.locator('dialog .build-ui-root[data-mounted="true"]')).toBeVisible();
  let fail;
  const gate = new Promise((resolve) => { fail = resolve; });
  const posts = await heldPosts(page, /\/job\/check-dialog-twice\/build\b/, async (route) => {
    if (posts.length > 1) return route.continue();
    await gate;
    return route.abort();
  });
  const button = page.locator('dialog').getByRole('button', { name: 'Build', exact: true });
  await button.click();
  await expect.poll(() => posts.length).toBe(1);
  await button.click();
  await page.waitForTimeout(500);
  expect(posts).toHaveLength(1);
  // Core says nothing when the fetch fails and leaves the form as it was.
  fail();
  await expect(async () => {
    await button.click();
    await expect.poll(() => posts.length, { timeout: 500 }).toBe(2);
  }).toPass({ timeout: 20_000 });
  await waitForBuild(request, 'check-dialog-twice', 2);
  expect(await lastNumber(request, 'check-dialog-twice')).toBe(2);
});

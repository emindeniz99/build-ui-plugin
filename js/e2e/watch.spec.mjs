// ui.watch: live data through ui.query, polled by host.js in the page and by
// the sandbox boot script in a frame. The two hold copies of one function, so
// every test here runs against both.
import { test, expect } from '@playwright/test';
import { pipelineJob, build, buildWithParameters, waitForBuild, watch } from './jenkins.mjs';

/** A job with one runtime: 'none' form, sandboxed or not; the build only echoes. */
function job(module, sandbox) {
  return `pipeline { agent none
    parameters { uiParameter(name: 'LIVE', sandbox: ${sandbox}, runtime: 'none', module: '''${module}''') }
    stages { stage('s') { steps { echo 'ok' } } } }`;
}

/** Where the form draws: the page's shadow root, or the document in the frame. */
const formOf = (page, sandbox) => (sandbox
  ? page.frameLocator('.build-ui-root iframe').locator('.build-ui-container')
  : page.locator('.build-ui-root .build-ui-container'));

for (const sandbox of [false, true]) {
  const where = sandbox ? 'in a sandboxed frame' : 'in the page';

  test(`ui.watch shows a new build without a reload, ${where}`, async ({ page, request }) => {
    const name = `watch-live-${sandbox ? 'boxed' : 'direct'}`;
    await pipelineJob(request, name, job(`
export default function mount({ root, ui }) {
  return ui.watch("jenkinsRuns", { job: ui.job, limit: 1 }, (runs, error) => {
    root.textContent = runs ? "#" + runs[0].number : "error: " + error.message
  }, { every: 5000 })
}`, sandbox));
    await build(request, name);
    const problems = await watch(page);
    await page.goto(`job/${name}/build?delay=0sec`);
    await expect(formOf(page, sandbox)).toHaveText('#1');
    expect((await buildWithParameters(request, name, {})).status()).toBe(201);
    await waitForBuild(request, name, 2);
    // The next answer comes at most 5 s later; nobody reloads the page.
    await expect(formOf(page, sandbox)).toHaveText('#2', { timeout: 15_000 });
    expect(problems, problems.join('\n')).toEqual([]);
  });

  test(`ui.watch backs off after failures, waits while the page is hidden and stops when told, ${where}`, async ({ page, request }) => {
    const name = `watch-timing-${sandbox ? 'boxed' : 'direct'}`;
    // Watcher A records when each answer came, by the page's clock, and stops with its button.
    // Watcher B only stops when the form goes away.
    await pipelineJob(request, name, job(`
export default function mount({ root, ui }) {
  root.innerHTML = "<button type=button>Stop</button><output></output>"
  const out = root.querySelector("output")
  const times = []
  const stop = ui.watch("jenkinsRuns", { job: ui.job, limit: 1 }, (runs, error) => {
    times.push(Date.now())
    out.dataset.times = times.join(",")
    out.textContent = runs ? "ok" : error.message
  }, { every: 5000 })
  root.querySelector("button").addEventListener("click", stop)
  ui.watch("jenkinsRuns", { job: ui.job, limit: 2 }, () => {}, { every: 5000 })
}`, sandbox));
    await build(request, name);

    let failing = false;
    const asked = { 1: 0, 2: 0 };
    await page.route(/\/build-ui\/query\/jenkinsRuns\?/, (route) => {
      asked[JSON.parse(new URL(route.request().url()).searchParams.get('args')).limit]++;
      return failing
        ? route.fulfill({ status: 503, contentType: 'application/json', body: '{"error":"upstream is down"}' })
        : route.fulfill({ status: 200, contentType: 'application/json', body: '[{"number":1}]' });
    });
    await page.clock.install();
    await page.goto(`job/${name}/build?delay=0sec`);
    const form = formOf(page, sandbox);
    const out = form.locator('output');
    await expect(out).toHaveText('ok');

    // The page's clock moves a second at a time; an answer that lands after a tick only makes its gap a second longer.
    const tick = async () => { await page.clock.runFor(1000); await page.waitForTimeout(25); };
    const until = async (n) => {
      for (let i = 0; i < 120 && asked[1] < n; i++) await tick();
      expect(asked[1]).toBe(n);
    };
    await until(2);
    failing = true;
    await until(5);
    await expect(out).toHaveText('upstream is down');
    failing = false;
    await until(7);
    await expect(out).toHaveText('ok');
    await expect.poll(async () => (await out.getAttribute('data-times')).split(',').length).toBe(7);
    const times = (await out.getAttribute('data-times')).split(',').map(Number);
    const gaps = times.slice(1).map((t, i) => Math.round((t - times[i]) / 1000));
    // 5 s while answers come, twice as long after each failure, 5 s again after a success.
    const expected = [5, 5, 10, 20, 40, 5];
    for (const [i, gap] of gaps.entries()) {
      expect(gap, `gaps ${gaps}`).toBeGreaterThanOrEqual(expected[i]);
      expect(gap, `gaps ${gaps}`).toBeLessThanOrEqual(expected[i] + 1);
    }

    // A hidden page asks nothing, and asks at once when it shows again.
    const frame = sandbox ? page.frames().find((f) => f.url() === 'about:srcdoc') : page.mainFrame();
    const setHidden = (hidden) => frame.evaluate((h) => {
      Object.defineProperty(document, 'hidden', { value: h, configurable: true });
      document.dispatchEvent(new Event('visibilitychange'));
    }, hidden);
    const seen = asked[1];
    await setHidden(true);
    for (let i = 0; i < 30; i++) await tick();
    expect(asked[1]).toBe(seen);
    await setHidden(false);
    await expect.poll(() => asked[1]).toBe(seen + 1);

    // The returned function stops A; removing the form stops B.
    await form.getByRole('button', { name: 'Stop' }).click();
    await page.evaluate(() => document.querySelector('.build-ui-root').remove());
    const a = asked[1];
    const b = asked[2];
    for (let i = 0; i < 30; i++) await tick();
    expect(asked[1]).toBe(a);
    expect(asked[2]).toBe(b);
    expect(b).toBeGreaterThan(5);
  });
}

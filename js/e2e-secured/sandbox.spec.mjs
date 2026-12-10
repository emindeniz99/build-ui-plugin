// A sandboxed form, for someone who signed in. The frame has an origin of its
// own and no session, so in a Jenkins that refuses anonymous requests it gets
// its boot script and module without one, and reads Jenkins only through
// ui.query, which the page runs as the viewer. The main suite
// (e2e/sandbox.spec.mjs) runs where anonymous may do everything.
import { test, expect, formJob } from './secured.mjs';

test('a sandboxed form works for a signed-in user although its frame has no session and cannot read the page', async ({ admin, as }) => {
  await formJob(admin, 'secured-sandbox', `export default async function mount({ root, ui }) {
  const report = { origin: self.origin }
  const attempt = async (name, fn) => {
    try { await fn(); report[name] = "succeeded" } catch (e) { report[name] = "failed: " + e.name }
  }
  await attempt("parentDom", () => parent.document.body.innerHTML)
  // The module's URL is <jenkins>/build-ui-sandbox/module/<token>.mjs.
  const jenkins = new URL("../../", import.meta.url).href
  await attempt("api", async () => { const r = await fetch(jenkins + "api/json"); await r.text() })
  report.runs = (await ui.query("jenkinsRuns", { job: ui.job })).map((run) => "#" + run.number + " " + run.result)
  ui.setValue(report)
  root.textContent = "done"
}`, 'sandbox: true,');

  const dev = await as('dev');
  const fromFrame = [];
  dev.on('request', (request) => { if (request.frame() !== dev.mainFrame()) fromFrame.push(request); });
  await dev.goto('job/secured-sandbox/build?delay=0sec');
  await expect(dev.frameLocator('.build-ui-root iframe').locator('body')).toContainText('done');
  expect(await dev.locator('.build-ui-root iframe').getAttribute('sandbox')).toBe('allow-scripts');

  expect(JSON.parse(await dev.locator('textarea.build-ui-value').inputValue())).toEqual({
    origin: 'null',
    parentDom: 'failed: SecurityError',
    api: 'failed: TypeError',
    // Only someone who may read the job gets its builds, so the page asked as dev.
    runs: ['#1 SUCCESS'],
  });
  // What the frame itself asked Jenkins for: at least its module and the fetch above.
  const asked = fromFrame.map((request) => new URL(request.url()).pathname);
  expect(asked.some((path) => /\/build-ui-sandbox\/module\/[^/]+\.mjs$/.test(path)), asked.join(' ')).toBeTruthy();
  expect(asked.some((path) => path.endsWith('/api/json')), asked.join(' ')).toBeTruthy();
  for (const request of fromFrame) {
    expect((await request.allHeaders()).cookie, `${request.url()} must not carry dev's session`).toBeUndefined();
  }
});

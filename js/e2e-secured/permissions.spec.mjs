// What a form's code and its queries give to someone who lacks a permission,
// and to a browser nobody signed in to. With security off every one of these
// checks passes, so the main suite cannot see them fail.
import { test, expect, run, keyOf, formJob, probeJob, probe } from './secured.mjs';

test('someone who may read a job but not build it is told which permission the branch list needs', async ({ admin, as }) => {
  const number = await probeJob(admin, 'secured-refs', { refs: ['gitRefs', { job: 'secured-refs' }] });
  const viewer = await as('viewer');
  const refused = viewer.waitForResponse((response) => response.url().includes('/build-ui/query/gitRefs'));
  const { refs } = await probe(viewer, 'secured-refs', number);
  // Jenkins's own 403 is an HTML page, and the form then had only "query gitRefs failed: HTTP 403" to show.
  expect((await refused).status()).toBe(403);
  expect(refs.error).toContain('Job/Build');

  // The check is the viewer's, not the job's: someone who may build gets past it, to the next reason.
  const dev = await probe(await as('dev'), 'secured-refs', number);
  expect(dev.refs.error).toBeTruthy();
  expect(dev.refs.error).not.toContain('permission');
});

test('a browser nobody signed in to gets no form code and no query answer', async ({ admin, as, browser, baseURL }) => {
  const text = `signed-in-only-${run}`;
  const module = `export default function mount({ root }) { root.textContent = "${text}" }`;
  await formJob(admin, 'secured-anonymous', module);
  const urls = [
    `build-ui/${keyOf(module)}`,
    `build-ui/query/jenkinsRuns?args=${encodeURIComponent('{"job":"secured-anonymous"}')}`,
    `build-ui/frame?runtime=none&module=${keyOf(module)}`,
  ];

  // Signed in, each URL answers, so a 403 below is about the session and not about the URL.
  const dev = await as('dev');
  await dev.goto('job/secured-anonymous/build?delay=0sec');
  await expect(dev.locator('.build-ui-container')).toHaveText(text);
  for (const url of urls) {
    expect((await dev.request.get(url)).status(), url).toBe(200);
  }

  const context = await browser.newContext({ baseURL });
  try {
    for (const url of urls) {
      const response = await context.request.get(url, { maxRedirects: 0 });
      expect(response.status(), url).toBe(403);
      expect(await response.text(), url).not.toContain(text);
    }
    // What a person sees: Jenkins sends them to the login page.
    const page = await context.newPage();
    await page.goto(urls[0]);
    await expect(page).toHaveURL(/\/login\?from=/);
    await expect(page.locator('body')).not.toContainText(text);
  } finally {
    await context.close();
  }
});

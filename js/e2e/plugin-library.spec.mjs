// A library that another plugin serves under <jenkins>/plugin/<shortName>/ (docs/design.md
// section 19, docs/extending.md). build-ui's own runtime bundle stands in for that plugin's
// file: same path shape, same server code, no new public file.
import { test, expect } from '@playwright/test';
import { pipelineJob, build, watch } from './jenkins.mjs';

const LIBRARY = 'plugin/build-ui/runtimes/preact11-htm3.js';
const MISSING = 'plugin/build-ui-no-such-plugin/library.js';

/** A runtime 'none' form whose module tries each URL, relative to its own, and submits what happened. */
function job(sandbox, urls) {
  const module = `
export default async function mount({ root, ui }) {
  const report = {}
  for (const [name, path] of ${JSON.stringify(Object.entries(urls))}) {
    try {
      const library = await import(new URL(path, import.meta.url).href)
      report[name] = "loaded, render is " + typeof library.render
    } catch (e) {
      report[name] = "failed: " + e.name
    }
  }
  ui.setValue(report)
  root.textContent = "done"
}`;
  return `properties([parameters([uiParameter(name: 'CFG', runtime: 'none', sandbox: ${sandbox}, module: '''${module}''')])])\necho 'ok'\n`;
}

test('a form on the page imports a library from another plugin\'s folder under enforced CSP', async ({ page, request }) => {
  // The module's URL is <jenkins>/build-ui/<sha256>.mjs, so ../plugin/ is <jenkins>/plugin/ under any context path.
  await pipelineJob(request, 'plugin-library-page', job(false, {
    library: `../${LIBRARY}`,
    // A plugin that is not installed: the form can catch it and say so.
    missing: `../${MISSING}`,
  }));
  await build(request, 'plugin-library-page');
  const problems = await watch(page);
  const res = await page.goto('job/plugin-library-page/build?delay=0sec');
  expect(res.headers()['content-security-policy']).toContain("script-src 'report-sample' 'self'");
  await expect(page.locator('.build-ui-root').locator('div')).toHaveText('done');

  expect(JSON.parse(await page.locator('textarea.build-ui-value').inputValue())).toEqual({
    library: 'loaded, render is function',
    missing: 'failed: TypeError',
  });
  // Jenkins answers the missing plugin's file with a 404 HTML page. Chromium logs the 404; Firefox 159
  // logs that it refused text/html as a module, naming the file. A CSP violation or anything else fails.
  const expected = (p) => !p.startsWith('CSP') && (p.includes('404') || p.includes(MISSING));
  expect(problems.filter((p) => !expected(p)), problems.join('\n')).toEqual([]);
});

test('a sandboxed form cannot import another plugin\'s library: Jenkins sends it without a CORS header', async ({ page, request }) => {
  // The frame's module URL is <jenkins>/build-ui-sandbox/module/<token>.mjs. Its origin is opaque, so
  // the browser loads modules in CORS mode, and only build-ui-sandbox answers with Access-Control-Allow-Origin.
  await pipelineJob(request, 'plugin-library-frame', job(true, {
    library: `../../${LIBRARY}`,
    sandboxRuntime: '../runtimes/preact11-htm3.js',
  }));
  await build(request, 'plugin-library-frame');
  const problems = await watch(page);
  await page.goto('job/plugin-library-frame/build?delay=0sec');
  await expect(page.frameLocator('.build-ui-root iframe').locator('body')).toContainText('done');

  expect(JSON.parse(await page.locator('textarea.build-ui-value').inputValue())).toEqual({
    library: 'failed: TypeError',
    // The same bundle with the CORS header loads, so the frame does import modules; the header is what is missing.
    sandboxRuntime: 'loaded, render is function',
  });
  expect(problems.filter((p) => p.startsWith('CSP')), 'CORS refuses the import, not CSP').toEqual([]);
});

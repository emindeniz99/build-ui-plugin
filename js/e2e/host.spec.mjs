// What the host page does around a form: how host.js gets loaded, what the page shows
// while a form loads, and what happens to the value when the controller refuses it.
import { test, expect } from '@playwright/test';
import { pipelineJob, build, watch } from './jenkins.mjs';

test('a form in core\'s in-page Build dialog mounts, although core loads host.js there as a classic script', async ({ page, request }) => {
  // The "New job page" experiment puts the build form in a lazy dialog (lib/layout/dialog.jelly).
  // Core's renderOnDemand sets the markup with innerHTML, which runs no script, and then loads each
  // <script src> of it with loadScript: a classic script, whatever its type attribute says, and once
  // per tag. A host.js that only works as a module leaves everyone in that dialog with raw JSON.
  const form = (name) => `uiParameter(name: '${name}', runtime: 'none', module: '''export default function mount({ root, ui }) {
    root.innerHTML = '<label>${name} <input></label>'
    root.querySelector('input').addEventListener('input', (e) => ui.setValue({ typed: e.target.value }))
  }''')`;
  await pipelineJob(request, 'dialog', `
    pipeline { agent none
      parameters { ${form('ONE')}
        ${form('TWO')} }
      stages { stage('s') { steps { echo 'ok' } } } }`);
  await build(request, 'dialog');
  const problems = await watch(page);
  const looks = [];
  page.on('request', (r) => { if (r.url().endsWith('/jenkins-look.css')) looks.push(r.url()); });
  await page.goto('job/dialog/');
  await page.evaluate(async () => {
    const html = await (await fetch('build?delay=0sec')).text();
    const markup = new DOMParser().parseFromString(html, 'text/html').querySelector('form[name="parameters"]').outerHTML;
    const holder = document.createElement('div');
    holder.innerHTML = markup;
    document.getElementById('main-panel').append(holder);
    await new Promise((done) => window.evalInnerHtmlScripts(markup, done));
  });

  await expect(page.locator('.build-ui-root[data-mounted="true"]')).toHaveCount(2);
  await expect(page.locator('textarea.build-ui-value').first()).toBeHidden();
  await page.getByLabel('TWO').fill('x');
  await expect(page.locator('textarea.build-ui-value').nth(1)).toHaveValue(/"typed": "x"/);
  // Two script tags, so core loaded host.js twice. It must start once: each start watches the whole page.
  expect(looks).toHaveLength(1);
  expect(problems, problems.join('\n')).toEqual([]);
});

// Takes the README screenshots of examples/deploy-console.Jenkinsfile, in
// Jenkins's default theme and in the Dark Theme plugin's, from a running
// `mvn hpi:run` (security off) with the Dark Theme plugin installed.
// Run: node js/lab/readme-shots.mjs . docs/images
// (CHROMIUM_EXECUTABLE_PATH picks a Chromium build, as in the e2e config.)
// The viewport is taller than the form, so Jenkins's sticky header and
// button bar never cover it.
import { chromium, request as pwRequest } from '@playwright/test';
import { readFileSync } from 'node:fs';
import path from 'node:path';

const [repo, out] = process.argv.slice(2);
const base = 'http://127.0.0.1:8080/jenkins/';
const api = await pwRequest.newContext({ baseURL: base });

async function crumb() {
  const res = await api.get('crumbIssuer/api/json');
  if (!res.ok()) return {};
  const j = await res.json();
  return { [j.crumbRequestField]: j.crumb };
}
const esc = (s) => s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
async function job(name, script) {
  const headers = { 'Content-Type': 'application/xml', ...(await crumb()) };
  await api.post(`job/${name}/doDelete`, { headers, maxRedirects: 0 });
  const xml = `<flow-definition plugin="workflow-job"><definition class="org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition" plugin="workflow-cps"><script>${esc(script)}</script><sandbox>true</sandbox></definition></flow-definition>`;
  const res = await api.post(`createItem?name=${name}`, { headers, data: xml });
  if (!res.ok()) throw new Error(`createItem ${res.status()}`);
}
async function last(name) {
  const r = await api.get(`job/${name}/api/json?tree=lastBuild[number,building]`);
  return (await r.json()).lastBuild;
}
async function waitDone(name, n) {
  for (;;) {
    const b = await last(name);
    if (b && b.number >= n && !b.building) return;
    await new Promise((r) => setTimeout(r, 500));
  }
}
async function run(name, params) {
  const n = ((await last(name))?.number ?? 0) + 1;
  const headers = await crumb();
  const res = params
    ? await api.post(`job/${name}/buildWithParameters`, { headers, form: params, maxRedirects: 0 })
    : await api.post(`job/${name}/build`, { headers, maxRedirects: 0 });
  if (res.status() !== 201) throw new Error(`build ${name}: ${res.status()}`);
  await waitDone(name, n);
}
async function groovy(script) {
  const res = await api.post('scriptText', { headers: await crumb(), form: { script } });
  const text = await res.text();
  if (!res.ok() || /Exception/.test(text)) throw new Error(text);
  return text;
}
const theme = (factory) => groovy(`
def d = jenkins.model.Jenkins.get().getDescriptorByType(io.jenkins.plugins.thememanager.ThemeManagerPageDecorator)
d.setTheme(new ${factory}())
d.save()
println 'ok'`);

const example = (f) => readFileSync(path.join(repo, 'examples', f), 'utf8');
await job('deploy-console', example('deploy-console.Jenkinsfile'));
await run('deploy-console');
const rollout = (v) => ({ ROLLOUT: JSON.stringify(v) });
await run('deploy-console', rollout({ ref: 'release/1.4', services: ['api', 'web'], env: 'prod', strategy: 'rolling', canaryPercent: 10 }));
await run('deploy-console', rollout({ ref: 'main', services: ['api'], env: 'staging', strategy: 'rolling', canaryPercent: 10 }));

const executablePath = process.env.CHROMIUM_EXECUTABLE_PATH;
const browser = await chromium.launch(executablePath ? { executablePath } : {});
const problems = [];
async function shoot(file) {
  const page = await browser.newPage({ viewport: { width: 1100, height: 2600 }, deviceScaleFactor: 2, baseURL: base });
  page.on('console', (m) => { if (m.type() === 'error') problems.push(`${file}: ${m.text()}`); });
  page.on('pageerror', (e) => problems.push(`${file}: ${e.message}`));
  await page.goto('job/deploy-console/build?delay=0sec');
  await page.locator('[data-env="staging"] .when').waitFor();
  await page.locator('label[data-env="prod"]').click();
  await page.locator('[data-ref="main"]').click();
  await page.locator('label[data-service="web"]').click();
  await page.locator('label[data-strategy="canary"]').click();
  await page.locator('input[name="canaryPercent"]').fill('25');
  await page.locator('.plan li').nth(1).waitFor();
  await page.mouse.move(0, 0);
  const form = page.locator('.build-ui-container').first();
  await form.screenshot({ path: path.join(out, file), animations: 'disabled' });
  await page.close();
}
try {
  await theme('io.jenkins.plugins.thememanager.none.NoOpThemeManagerFactory');
  await shoot('deploy-console-light.png');
  await theme('io.jenkins.plugins.darktheme.DarkThemeManagerFactory');
  await shoot('deploy-console-dark.png');
} finally {
  await theme('io.jenkins.plugins.thememanager.none.NoOpThemeManagerFactory');
  await browser.close();
}
console.log(problems.length ? problems.join('\n') : 'no console errors');

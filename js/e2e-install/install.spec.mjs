// What an administrator does with a Release's build-ui.hpi: upload it on
// the Deploy Plugin page of a Jenkins that runs in production mode, then
// open a form. BUILD_UI_HPI names the file (default: target/build-ui.hpi).
// The job is a freestyle one, so the test also holds where Pipeline and
// Git, which build-ui uses only when they are there, are not installed.
import { test, expect } from '@playwright/test';
import { fileURLToPath } from 'node:url';
import { groovy, watch, waitForBuild } from '../e2e/jenkins.mjs';

const hpi = process.env.BUILD_UI_HPI || fileURLToPath(new URL('../../target/build-ui.hpi', import.meta.url));
const installed = (request) => groovy(request, "print jenkins.model.Jenkins.get().pluginManager.getPlugin('build-ui')?.active");

test.describe.configure({ mode: 'serial' });

test('Deploy Plugin installs build-ui.hpi without a restart', async ({ page, request }) => {
  expect(await groovy(request, 'print hudson.Main.isDevelopmentMode'), 'this test is about production mode').toBe('false');
  expect(await installed(request), 'build-ui is there before the test installs it').toBe('null');

  await page.goto('manage/pluginManager/advanced');
  await page.locator('form[name="uploadPlugin"] input[type="file"]').setInputFiles(hpi);
  await page.locator('form[name="uploadPlugin"]').getByRole('button', { name: 'Deploy' }).click();
  await expect.poll(() => installed(request), { timeout: 60_000 }).toBe('true');

  expect(await groovy(request, 'print jenkins.model.Jenkins.get().pluginManager.failedPlugins*.cause')).toBe('[]');
  // An extension that needs a plugin which is not there must stay out quietly, not fail in the administrator's log.
  expect(await groovy(request, `print jenkins.model.Jenkins.logRecords.findAll { it.level.intValue() >= 900 }
    .collect { it.loggerName + ': ' + it.message + ' ' + it.thrown }.findAll { it =~ /build-?ui/ }`)).toBe('[]');
});

test('a form works in production mode, and its value reaches the build', async ({ page, request }) => {
  await groovy(request, `
    import io.jenkins.plugins.buildui.UiParameterDefinition
    def jenkins = jenkins.model.Jenkins.get()
    jenkins.getItem('install')?.delete()
    def d = new UiParameterDefinition('CFG')
    d.runtime = 'preact11-htm3'
    d.schema = '{"type":"object","properties":{"env":{"enum":["dev","prod"]}}}'
    d.defaultJson = '{"env":"dev"}'
    d.module = '''export default function mount({ root, ui, runtime: { html, render } }) {
      render(html\`<label>Environment <select onChange=\${(e) => ui.setValue({ env: e.target.value })}>
        <option>dev</option><option>prod</option></select></label>\`, root)
    }'''
    def job = jenkins.createProject(hudson.model.FreeStyleProject, 'install')
    job.addProperty(new hudson.model.ParametersDefinitionProperty(d))
    job.save()`);
  const problems = await watch(page);
  const res = await page.goto('job/install/build?delay=0sec');
  // Jenkins enforces its policy by default from 2.591 on; an older one in production mode only reports.
  const [major, minor] = res.headers()['x-jenkins'].split('.').map(Number);
  const enforced = major > 2 || minor >= 591;
  expect(res.headers()[`content-security-policy${enforced ? '' : '-report-only'}`]).toContain('script-src');
  expect(res.headers()[`content-security-policy${enforced ? '-report-only' : ''}`]).toBeUndefined();

  await page.getByLabel('Environment').selectOption('prod');
  await page.getByRole('button', { name: 'Build', exact: true }).click();
  await waitForBuild(request, 'install', 1);
  const build = await (await request.get('job/install/1/api/json?tree=actions[parameters[name,value]]')).json();
  expect(build.actions.flatMap((a) => a.parameters ?? [])).toEqual([expect.objectContaining({ name: 'CFG', value: '{"env":"prod"}' })]);
  expect(problems, problems.join('\n')).toEqual([]);
});

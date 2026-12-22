// The Rebuild plugin in a browser: its page shows the form of the job with
// the old build's value, and its button starts a build with the new one. It
// is installed on the newer Jenkins lines only (pom.xml, profile
// rebuild-plugin); on the minimum line the Java tests use a stand-in.
import { test, expect } from '@playwright/test';
import { pipelineJob, build, buildWithParameters, waitForBuild, consoleText, watch } from './jenkins.mjs';

test('Rebuild shows the form with the old value, and the changed value reaches the new build', async ({ page, request }) => {
  const jenkins = await request.get('pluginManager/api/json?depth=1&tree=plugins[shortName]');
  const [major, minor] = jenkins.headers()['x-jenkins'].split('.').map(Number);
  test.skip(major === 2 && minor < 580, 'Rebuild cannot be installed on 2.541.1: its dependencies need Jenkins 2.541.3');
  expect((await jenkins.json()).plugins.map((p) => p.shortName)).toContain('rebuild');

  await pipelineJob(request, 'rebuild', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'none', defaultJson: '{"branch":"main"}', module: '''export default function mount({ root, ui }) {
        root.innerHTML = '<label>Branch <input></label>'
        const input = root.querySelector('input')
        input.value = ui.value.branch
        input.addEventListener('input', () => ui.setValue({ branch: input.value }))
      }''') }
      stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  await build(request, 'rebuild');
  expect((await buildWithParameters(request, 'rebuild', { CFG: '{"branch":"release/1"}' })).status()).toBe(201);
  await waitForBuild(request, 'rebuild', 2);

  const problems = await watch(page);
  await page.goto('job/rebuild/2/rebuild/parameterized');
  const branch = page.getByLabel('Branch');
  await expect(branch).toHaveValue('release/1');
  await branch.fill('release/2');
  await page.getByRole('button', { name: 'Rebuild', exact: true }).click();
  await waitForBuild(request, 'rebuild', 3);
  expect(await consoleText(request, 'rebuild', 3)).toContain('CFG={"branch":"release/2"}');
  expect(problems, problems.join('\n')).toEqual([]);
});

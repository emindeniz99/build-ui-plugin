// The two motivating forms from the RFC (docs/design.md), in their generic
// versions under examples/, driven in a real browser against a real Jenkins.
import { test, expect } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import {
  pipelineJob, scmPipelineJob, build, buildWithParameters, waitForBuild, lastNumber, consoleText, watch, groovy,
} from './jenkins.mjs';

const example = (name) => readFileSync(new URL(`../../examples/${name}`, import.meta.url), 'utf8');

async function submit(page, request, job) {
  const next = (await lastNumber(request, job)) + 1;
  await page.getByRole('button', { name: 'Build', exact: true }).click();
  await waitForBuild(request, job, next);
  return consoleText(request, job, next);
}

test('parallel-envs: cards show each environment\'s last build from structured history', async ({ page, request }) => {
  await pipelineJob(request, 'parallel-envs', example('parallel-envs.Jenkinsfile'));
  // #1 registers the parameter and runs without it, as every declarative pipeline's first build does.
  await build(request, 'parallel-envs');
  // #2 runs with the default value. A parameterized job answers a bare POST build with 400.
  expect((await buildWithParameters(request, 'parallel-envs', {})).status()).toBe(201);
  await waitForBuild(request, 'parallel-envs', 2);
  const res = await buildWithParameters(request, 'parallel-envs', {
    DEPLOY: JSON.stringify({ branch: 'feature/a', envs: ['env-2', 'env-3'], services: ['api'], autoDeploy: true }),
  });
  expect(res.status()).toBe(201);
  await waitForBuild(request, 'parallel-envs', 3);

  const problems = await watch(page);
  await page.goto('job/parallel-envs/build?delay=0sec');
  await expect(page.locator('[data-env="env-2"] .state')).toHaveText('feature/a');
  await expect(page.locator('[data-env="env-2"] .when')).toHaveText(/^#3 succeeded /);
  await expect(page.locator('[data-env="env-1"] .state')).toHaveText('main');
  await expect(page.locator('[data-env="env-1"] .when')).toHaveText(/^#2 succeeded /);
  await expect(page.locator('[data-env="env-6"] .state')).toHaveText('Nothing built yet');
  // The branches this job built are one click away, newest first.
  await expect(page.locator('.chip')).toHaveText(['feature/a', 'main']);

  await page.locator('input[name="search"]').fill('stress');
  await expect(page.locator('[data-env]')).toHaveCount(1);
  await page.locator('button[name="select-all"]').click();
  await page.locator('input[name="search"]').fill('');
  await page.locator('input[name="svc-worker"]').check();
  // Picking an environment that runs another branch shows what the build replaces.
  await page.locator('label[data-env="env-2"]').click();
  await expect(page.locator('[data-env="env-2"] .change')).toHaveText('→ main');
  await page.locator('label[data-env="env-2"]').click();
  await expect(page.locator('.count')).toHaveText('2 of 8 selected');
  await expect(page.locator('.headline')).toHaveText('Build api and worker from main, then deploy to env-1 and stress-test.');

  const log = await submit(page, request, 'parallel-envs');
  expect(log).toContain('DEPLOY={"branch":"main","envs":["env-1","stress-test"],"services":["api","worker"],"autoDeploy":true}');
  expect(log).toContain('Building [api, worker] from main for [env-1, stress-test]');
  expect(problems, problems.join('\n')).toEqual([]);
});

test('parallel-envs: the controller rejects an empty environment list', async ({ request }) => {
  await pipelineJob(request, 'parallel-envs-strict', example('parallel-envs.Jenkinsfile'));
  await build(request, 'parallel-envs-strict');
  const res = await buildWithParameters(request, 'parallel-envs-strict', {
    DEPLOY: JSON.stringify({ branch: 'main', envs: [], services: ['api'], autoDeploy: false }),
  });
  expect(res.status()).toBe(400);
  expect(await res.text()).toContain('/envs: must have at least 1 item');
});

test('cascade: the choices follow the environment, and the controller refuses what the form does not offer', async ({ page, request }) => {
  await pipelineJob(request, 'cascade', example('cascade.Jenkinsfile'));
  await build(request, 'cascade');
  const problems = await watch(page);
  await page.goto('job/cascade/build?delay=0sec');
  const cluster = page.getByLabel('Cluster');
  await expect(cluster.locator('option')).toHaveText(['Shared development cluster']);
  await expect(page.getByLabel('Change ticket')).toHaveCount(0);

  await page.getByLabel('Environment').selectOption({ label: 'Production' });
  await expect(page.getByRole('status').filter({ hasText: '“Shared development cluster” is not one of these choices, so it was cleared.' })).toBeVisible();
  await cluster.selectOption({ label: 'Europe (Dublin)' });
  await page.getByLabel('Change ticket').fill('OPS-12');
  const log = await submit(page, request, 'cascade');
  expect(log).toContain('Deploying to cluster prod-eu-1 in production');
  expect(problems, problems.join('\n')).toEqual([]);

  // Nobody has to use the form, so the controller holds each rule by itself.
  for (const [value, answer] of [
    [{ environment: 'staging', cluster: 'prod-eu-1' }, '/cluster: must be one of ["staging-eu","staging-us"] while environment is "staging"'],
    [{ environment: 'production', cluster: 'prod-eu-1' }, '/ticket: Change ticket is required'],
  ]) {
    const res = await buildWithParameters(request, 'cascade', { TARGET: JSON.stringify(value) });
    expect(res.status()).toBe(400);
    expect((await res.text()).replaceAll('&quot;', '"').replaceAll('&#034;', '"')).toContain(answer);
  }
  expect((await buildWithParameters(request, 'cascade', { TARGET: '{"environment":"staging","cluster":"staging-eu"}' })).status()).toBe(201);
});

test('schema-form lists refs for x-git-ref and builds for x-enum-from, from the real providers', async ({ page, request }) => {
  const repo = mkdtempSync(path.join(tmpdir(), 'build-ui-schema-refs-'));
  const git = (...args) => execFileSync('git', ['-C', repo, ...args], { stdio: 'pipe' });
  git('init', '-q', '-b', 'main');
  writeFileSync(path.join(repo, 'Jenkinsfile'), `pipeline { agent none
    parameters { uiParameter(name: 'CFG', defaultJson: '{"ref":"main"}', schema: '''{"type": "object", "required": ["ref"], "properties": {
      "ref": {"type": "string", "title": "Ref", "x-git-ref": true},
      "tag": {"type": "string", "title": "Tag", "x-git-ref": "tag"},
      "back": {"type": "integer", "title": "Roll back to", "x-enum-from":
        {"query": "jenkinsRuns", "args": {"limit": 20}, "value": "/number", "label": "/displayName"}}}}''') }
    stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  git('add', 'Jenkinsfile');
  git('-c', 'user.name=t', '-c', 'user.email=t@example.invalid', 'commit', '-q', '-m', 'refs');
  git('branch', 'release/1.x');
  for (const tag of ['v1.2.0', 'v1.10.0']) git('tag', tag);
  await scmPipelineJob(request, 'schema-refs', pathToFileURL(repo).href);
  await build(request, 'schema-refs');
  const problems = await watch(page);
  await page.goto('job/schema-refs/build?delay=0sec');

  const options = (name) => page.getByRole('combobox', { name, exact: true }).locator('option');
  await expect(options('Ref')).toHaveText(['main', 'release/1.x', /^v1.*\(tag\)$/, /^v1.*\(tag\)$/]);
  await expect(options('Tag')).toHaveText(['(none)', 'v1.10.0', 'v1.2.0']);
  await expect(options('Roll back to')).toHaveText(['(none)', '#1']);
  await page.getByRole('combobox', { name: 'Ref', exact: true }).selectOption('release/1.x');
  await page.getByRole('combobox', { name: 'Tag', exact: true }).selectOption('v1.10.0');
  await page.getByRole('combobox', { name: 'Roll back to', exact: true }).selectOption({ label: '#1' });
  const log = await submit(page, request, 'schema-refs');
  expect(log).toContain('CFG={"ref":"release/1.x","tag":"v1.10.0","back":1}');
  expect(problems, problems.join('\n')).toEqual([]);
});

test('release: refs come from the job\'s repository, newest version first, and x-git-ref guards the value', async ({ page, request }) => {
  const repo = mkdtempSync(path.join(tmpdir(), 'build-ui-release-'));
  const git = (...args) => execFileSync('git', ['-C', repo, ...args], { stdio: 'pipe' });
  git('init', '-q', '-b', 'main');
  writeFileSync(path.join(repo, 'Jenkinsfile'), example('release.Jenkinsfile'));
  git('add', 'Jenkinsfile');
  git('-c', 'user.name=t', '-c', 'user.email=t@example.invalid', 'commit', '-q', '-m', 'release pipeline');
  git('branch', 'release/1.x');
  for (const tag of ['v1.0.0', 'v1.2.0', 'v1.10.0', 'nightly']) git('tag', tag);

  await scmPipelineJob(request, 'release', pathToFileURL(repo).href);
  await build(request, 'release'); // registers the parameter and records the checkout
  const problems = await watch(page);
  await page.goto('job/release/build?delay=0sec');

  const tags = page.locator('select[name="baseTag"] option');
  await expect(tags).toHaveText(['v1.10.0', 'v1.2.0', 'v1.0.0']);
  // version-desc sorts branches too; the form still preselects the default branch.
  await expect(page.locator('select[name="branch"] option')).toHaveText(['release/1.x', 'main']);
  await expect(page.locator('select[name="branch"]')).toHaveValue('main');
  await page.locator('select[name="baseTag"]').selectOption('v1.10.0');
  // Each bump shows the version it would make before anyone picks it.
  await expect(page.locator('[data-bump="major"] .next')).toHaveText('v2.0.0');
  await page.locator('input[name="bump"][value="minor"]').check();
  await expect(page.locator('[name="next-tag"]')).toHaveText('v1.11.0');
  await page.locator('input[name="override"]').fill('1.0.nightly-rc');
  await expect(page.locator('[name="next-tag"]')).toHaveText('1.0.nightly-rc');
  await page.locator('input[name="override"]').fill('');
  await page.locator('select[name="branch"]').selectOption('release/1.x');
  // Both refs are in the lists, so no refusal hint shows and the review says what the build does.
  await expect(page.locator('.hint.bad')).toHaveCount(0);
  await expect(page.locator('.caption')).toHaveText('Builds release/1.x and tags it v1.11.0.');

  const log = await submit(page, request, 'release');
  expect(log).toContain('RELEASE={"branch":"release/1.x","baseTag":"v1.10.0","bump":"minor"}');
  expect(problems, problems.join('\n')).toEqual([]);

  const bad = await buildWithParameters(request, 'release', {
    RELEASE: JSON.stringify({ branch: 'main', baseTag: 'v9.9.9', bump: 'patch' }),
  });
  expect(bad.status()).toBe(400);
  expect(await bad.text()).toContain("/baseTag: 'v9.9.9' is not a tag of release's repository");
});

// The form lists 50 v* tags, and Jenkins accepts any tag the repository has. A default older than the
// newest 50 used to be called a tag Jenkins refuses, and the review promised no build, while Jenkins built it.
test('release: a ref older than the newest 50 is not called missing, and one the repository lacks is', async ({ page, request }) => {
  const repo = mkdtempSync(path.join(tmpdir(), 'build-ui-release-'));
  const git = (...args) => execFileSync('git', ['-C', repo, ...args], { stdio: 'pipe' });
  git('init', '-q', '-b', 'main');
  writeFileSync(path.join(repo, 'Jenkinsfile'), example('release.Jenkinsfile'));
  git('add', 'Jenkinsfile');
  git('-c', 'user.name=t', '-c', 'user.email=t@example.invalid', 'commit', '-q', '-m', 'release pipeline');
  // v1.0.0, the form's default, is the oldest of 60, so the list of the newest 50 lacks it.
  for (let minor = 0; minor < 60; minor++) git('tag', `v1.${minor}.0`);

  await scmPipelineJob(request, 'release-many', pathToFileURL(repo).href);
  await build(request, 'release-many');
  const problems = await watch(page);
  await page.goto('job/release-many/build?delay=0sec');
  const baseTag = page.locator('select[name="baseTag"]');
  await expect(baseTag).toBeEnabled();
  await expect(baseTag.locator('option')).toHaveCount(51);
  await expect(baseTag.locator('option:checked')).toHaveText('v1.0.0 (not in the list)');
  // The repository has it, so nothing says Jenkins refuses it, and the review says what the build does.
  await expect(page.locator('.caption')).toHaveText('Builds main and tags it v1.0.1.');
  await expect(page.locator('.hint.bad')).toHaveCount(0);
  await expect(baseTag).not.toHaveAttribute('aria-describedby');
  const log = await submit(page, request, 'release-many');
  expect(log).toContain('RELEASE={"branch":"main","baseTag":"v1.0.0","bump":"patch"}');

  // Without v1.0.0 in the repository the form says that Jenkins refuses it, and Jenkins does.
  git('tag', '-d', 'v1.0.0');
  // gitRefs keeps a repository's refs for 30 s per job; a job of another name asks the repository again.
  await scmPipelineJob(request, 'release-lacking', pathToFileURL(repo).href);
  await build(request, 'release-lacking');
  await page.goto('job/release-lacking/build?delay=0sec');
  const refusal = 'Jenkins refuses a tag the repository does not have. Pick one from the list.';
  await expect(page.locator('#baseTag-gone')).toHaveText(refusal);
  await expect(baseTag).toHaveAccessibleDescription(refusal);
  await expect(page.locator('.review')).not.toContainText('Builds');
  expect(problems, problems.join('\n')).toEqual([]);
  const bad = await buildWithParameters(request, 'release-lacking', {
    RELEASE: JSON.stringify({ branch: 'main', baseTag: 'v1.0.0', bump: 'patch' }),
  });
  expect(bad.status()).toBe(400);
  expect(await bad.text()).toContain("/baseTag: 'v1.0.0' is not a tag of release-lacking's repository");
});

test('deploy-console: the job\'s own deploys drive the cards, the production check and the plan', async ({ page, request }) => {
  const job = 'deploy-console';
  await pipelineJob(request, job, example('deploy-console.Jenkinsfile'));
  await build(request, job); // #1 registers the parameter
  const deploy = async (value) => {
    const next = (await lastNumber(request, job)) + 1;
    expect((await buildWithParameters(request, job, { ROLLOUT: JSON.stringify(value) })).status()).toBe(201);
    await waitForBuild(request, job, next);
  };
  await deploy({ ref: 'release/1.4', services: ['api', 'web'], env: 'prod', strategy: 'rolling', canaryPercent: 10 }); // #2
  await deploy({ ref: 'main', services: ['api'], env: 'staging', strategy: 'rolling', canaryPercent: 10 }); // #3

  const problems = await watch(page);
  await page.goto(`job/${job}/build?delay=0sec`);
  // Each environment shows its last deploy, so nobody has to open old builds to see what runs where.
  await expect(page.locator('[data-env="staging"] .when')).toHaveText(/^#3 succeeded /);
  await expect(page.locator('[data-env="prod"] .state')).toHaveText('release/1.4');
  await expect(page.locator('[data-env="dev"] .state')).toHaveText('Nothing deployed yet');
  // A service card says what runs on the chosen environment (staging by default).
  await expect(page.locator('[data-service="api"] .ver')).toHaveText('main #3');
  await expect(page.locator('[data-service="web"] .caption')).toHaveText('Not on Staging yet');
  await expect(page.locator('.chip')).toHaveText(['main', 'release/1.4']);
  // Without an ArgoCD server the cards show no live status and the form asks ArgoCD nothing.
  await expect(page.locator('.cluster')).toHaveCount(0);

  // Production warns about a ref that never passed staging and confirms one that did.
  await page.locator('label[data-env="prod"]').click();
  await page.locator('[data-ref="release/1.4"]').click();
  await expect(page.locator('.note')).toHaveText('release/1.4 has not passed staging yet. Production serves customers.');
  await page.locator('[data-ref="main"]').click();
  await expect(page.locator('.note')).toHaveText('main passed staging in #3.');
  // A selected service that runs another ref there shows the change.
  await expect(page.locator('[data-service="api"] .ver')).toHaveText('release/1.4 → main');

  await page.locator('label[data-service="web"]').click();
  await page.locator('label[data-strategy="canary"]').click();
  await page.locator('input[name="canaryPercent"]').fill('25');
  await expect(page.locator('.pct')).toHaveText('25%');
  await expect(page.locator('.headline')).toHaveText('Canary api and web from main to Production.');
  await expect(page.locator('.plan li').nth(1)).toHaveText('Send 25% of Production traffic to the new version');

  const log = await submit(page, request, job);
  expect(log).toContain('ROLLOUT={"ref":"main","services":["api","web"],"env":"prod","strategy":"canary","canaryPercent":25}');
  expect(log).toContain('Deploying [api, web] from main to prod, canary at 25%');
  expect(problems, problems.join('\n')).toEqual([]);
});

test('deploy-console: with an ArgoCD server, each service card shows live health and follows the cluster', async ({ page, request }) => {
  // A fake ArgoCD: application <service>-<environment>, all healthy unless a test changes one.
  const apps = new Map();
  for (const service of ['api', 'web', 'worker', 'scheduler']) {
    for (const env of ['dev', 'staging', 'prod']) apps.set(`${service}-${env}`, ['Healthy', 'Synced']);
  }
  apps.set('web-staging', ['Progressing', 'OutOfSync']);
  const argo = createServer((req, res) => {
    const name = decodeURIComponent(req.url.replace('/api/v1/applications/', ''));
    const [health, sync] = apps.get(name) ?? [];
    if (!health) { res.writeHead(404).end('{}'); return; }
    res.writeHead(200, { 'Content-Type': 'application/json' }).end(JSON.stringify({
      metadata: { name }, spec: { project: 'shop', destination: { namespace: name } },
      status: { health: { status: health }, sync: { status: sync, revision: 'abc123' }, summary: { images: [`registry.example.com/${name}:1.4.2`] } },
    }));
  });
  await new Promise((resolve) => argo.listen(0, '127.0.0.1', resolve));
  const config = 'io.jenkins.plugins.buildui.BuildUiConfiguration.get()';
  await groovy(request, `${config}.setArgoCdServers([new io.jenkins.plugins.buildui.ArgoCdServer('default', 'http://127.0.0.1:${argo.address().port}', null)])`);
  try {
    const job = 'deploy-console-live';
    await pipelineJob(request, job, example('deploy-console.Jenkinsfile'));
    await build(request, job);
    const problems = await watch(page);
    await page.goto(`job/${job}/build?delay=0sec`);
    const api = page.locator('[data-service="api"] .cluster');
    await expect(api).toHaveText('Healthy · Synced');
    await expect(page.locator('[data-service="web"] .cluster')).toHaveText('Progressing · OutOfSync');

    // Another environment means that environment's applications.
    apps.set('api-prod', ['Degraded', 'Synced']);
    await page.locator('label[data-env="prod"]').click();
    await expect(api).toHaveText('Degraded · Synced');
    await expect(api.locator('.dot')).toHaveClass(/\bbad\b/);

    // A change in the cluster reaches the open form: at most ArgoCD's 10 s cache plus the 10 s period.
    apps.set('api-prod', ['Healthy', 'Synced']);
    await expect(api).toHaveText('Healthy · Synced', { timeout: 30_000 });
    expect(problems, problems.join('\n')).toEqual([]);
  } finally {
    await groovy(request, `${config}.setArgoCdServers([])`);
    argo.closeAllConnections();
    argo.close();
  }
});

test('deploy-console: the controller rejects an unknown strategy and too much canary traffic', async ({ request }) => {
  await pipelineJob(request, 'deploy-console-strict', example('deploy-console.Jenkinsfile'));
  await build(request, 'deploy-console-strict');
  const res = await buildWithParameters(request, 'deploy-console-strict', {
    ROLLOUT: JSON.stringify({ ref: 'main', services: ['api'], env: 'prod', strategy: 'all-at-once', canaryPercent: 80 }),
  });
  expect(res.status()).toBe(400);
  const body = await res.text();
  expect(body).toContain('/strategy: must be one of');
  expect(body).toMatch(/\/canaryPercent: must be (<|&lt;)= 50/);
});

test('two forms on one page share one download of their runtime', async ({ page, request }) => {
  await pipelineJob(request, 'two-forms', `
    pipeline { agent none
      parameters {
        uiParameter(name: 'A', module: 'export default ({ root, runtime: { html, render } }) => render(html\`<p class="a">first</p>\`, root)')
        uiParameter(name: 'B', module: 'export default ({ root, runtime: { html, render } }) => render(html\`<p class="b">second</p>\`, root)')
      }
      stages { stage('s') { steps { echo "A=\${params.A} B=\${params.B}" } } } }`);
  await build(request, 'two-forms');
  const runtimeRequests = [];
  page.on('request', (r) => { if (r.url().includes('/runtimes/preact11-htm3.js')) runtimeRequests.push(r.url()); });
  await page.goto('job/two-forms/build?delay=0sec');
  await expect(page.locator('p.a')).toHaveText('first');
  await expect(page.locator('p.b')).toHaveText('second');
  expect(runtimeRequests).toHaveLength(1);
});

// docs/cookbook.md is code people copy into their Jenkinsfile. Every groovy
// block on that page must pass the checker and work in the preview under
// Jenkins's enforced CSP, or the page hands out a recipe that fails on the
// reader's Jenkins. The interactions below are the behaviour each recipe's
// text promises.
import { test, expect } from '@playwright/test';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { checkSource } from '../scripts/check.mjs';
import { startPreview } from './server.mjs';

const repo = fileURLToPath(new URL('../../', import.meta.url));
const cookbook = readFileSync(path.join(repo, 'docs/cookbook.md'), 'utf8');

// Each groovy block with the "## " heading it stands under.
const recipes = [];
const headings = [];
let heading = null;
for (const [, title, code] of cookbook.matchAll(/^## (.+)$|^```groovy\n([\s\S]*?)^```$/gm)) {
  if (title !== undefined) headings.push(heading = title);
  else recipes.push({ heading, code });
}

const value = async (page, name) => JSON.parse(await page.locator(`.preview-value[data-for="${name}"] .preview-json`).textContent());
const panel = (page, name) => page.locator(`.preview-value[data-for="${name}"]`);

// What the person does in each recipe, and what the page says happens.
const interactions = {
  'Dependent options (cascade)': async (page) => {
    const cluster = page.getByLabel('Cluster');
    await expect(cluster.locator('option')).toHaveText(['Shared development cluster']);
    await page.getByLabel('Environment').selectOption({ label: 'Production' });
    await expect(cluster.locator('option')).toHaveText(['Choose…', 'Europe (Dublin)', 'Europe (Frankfurt)', 'United States (Virginia)']);
    await expect(page.getByText('“Shared development cluster” is not one of these choices, so it was cleared.')).toBeVisible();
    await expect.poll(() => value(page, 'TARGET')).toEqual({ environment: 'production' });
    await expect(panel(page, 'TARGET').locator('.preview-errors li')).toHaveText(['/cluster: Cluster is required', '/ticket: Change ticket is required']);
    await cluster.selectOption('prod-us-1');
    await page.getByLabel('Change ticket').fill('OPS-12');
    await expect.poll(() => value(page, 'TARGET')).toEqual({ environment: 'production', cluster: 'prod-us-1', ticket: 'OPS-12' });
    await expect(panel(page, 'TARGET')).toHaveAttribute('data-valid', 'true');
    await page.getByLabel('Environment').selectOption('staging');
    await expect(page.getByLabel('Change ticket')).toHaveCount(0);
    await cluster.selectOption('staging-us');
    await expect.poll(() => value(page, 'TARGET')).toEqual({ environment: 'staging', cluster: 'staging-us' });
    await expect(panel(page, 'TARGET')).toHaveAttribute('data-valid', 'true');
  },
  'Choices from a server (`x-enum-from`)': async (page) => {
    const version = page.getByRole('combobox', { name: 'Version', exact: true });
    await expect(version.locator('option')).toHaveText(['1.4.2 (latest)', '1.4.1']);
    await page.getByLabel('Service').selectOption('web');
    await expect.poll(() => value(page, 'ROLLOUT')).toEqual({ service: 'web' });
    await expect(version.locator('option')).toHaveText(['Choose…', '3.0.0 (latest)', '2.9.5']);
    await version.selectOption('2.9.5');
    await expect.poll(() => value(page, 'ROLLOUT')).toEqual({ service: 'web', version: '2.9.5' });
    // A version the list does not have can be typed: nobody but the pattern refuses it.
    await page.getByRole('button', { name: 'Type a value for Version' }).click();
    await page.getByRole('textbox', { name: 'Version', exact: true }).fill('9.9.9');
    await expect(panel(page, 'ROLLOUT')).toHaveAttribute('data-valid', 'true');
  },
  'Show or hide a field': async (page) => {
    const notes = page.getByLabel('Notes for the announcement');
    await expect(notes).toHaveCount(0);
    await page.getByLabel('Announce the release').check();
    await notes.fill('Out on Monday');
    await expect.poll(() => value(page, 'RELEASE')).toEqual({ version: '1.0.0', announce: true, notes: 'Out on Monday' });
    // Hidden again: the value must not keep what the person can no longer see.
    await page.getByLabel('Announce the release').uncheck();
    await expect(notes).toHaveCount(0);
    await expect.poll(() => value(page, 'RELEASE')).toEqual({ version: '1.0.0', announce: false });
  },
  'Required when another field has a value': async (page) => {
    await expect(page.getByLabel('Change ticket')).toHaveCount(0);
    await page.getByLabel('Environment').selectOption('production');
    await expect(panel(page, 'DEPLOY').locator('.preview-errors li')).toHaveText(['/ticket: Change ticket is required', '/confirm: must be true']);
    await page.getByLabel('Change ticket').fill('OPS-12');
    await page.getByLabel('I told the team on call').check();
    await expect.poll(() => value(page, 'DEPLOY')).toEqual({ environment: 'production', ticket: 'OPS-12', confirm: true });
    await expect(panel(page, 'DEPLOY')).toHaveAttribute('data-valid', 'true');
    await page.getByLabel('Environment').selectOption('staging');
    await expect.poll(() => value(page, 'DEPLOY')).toEqual({ environment: 'staging' });
    await expect(panel(page, 'DEPLOY')).toHaveAttribute('data-valid', 'true');
  },
  'Choose several values': async (page) => {
    const select = page.locator('select[name="services"]');
    // The stored value shows as selected when the form opens.
    await expect(select).toHaveValues(['api']);
    await select.selectOption(['worker', 'api']);
    await expect.poll(() => value(page, 'SERVICES')).toEqual({ services: ['api', 'worker'] });
    await expect(select).toHaveValues(['api', 'worker']);
  },
  'Pick a branch or tag (`gitRefs`)': async (page) => {
    await expect(page.locator('select[name="branch"] option')).toHaveText(['main', 'release/1.4']);
    await expect(page.locator('select[name="branch"]')).toHaveValue('main');
    await page.locator('select[name="branch"]').selectOption('release/1.4');
    await expect.poll(() => value(page, 'SOURCE')).toEqual({ branch: 'release/1.4' });
    await expect(page.locator('input[name="typed"]')).toHaveCount(0);
  },
  'Show live status (`ui.watch`)': async (page) => {
    await expect(page.locator('.status')).toHaveText('Running now: #7');
    await expect(page.locator('.problem')).toHaveCount(0);
    await page.locator('input[name="version"]').fill('1.4.0');
    await expect.poll(() => value(page, 'ROLLOUT')).toEqual({ version: '1.4.0' });
  },
  'Read the value in the Pipeline': async (page) => {
    await page.getByLabel('worker').check();
    await expect.poll(() => value(page, 'DEPLOY')).toEqual({ environment: 'staging', services: ['api', 'worker'], message: '' });
  },
};

test('the page has recipes, and each one stands under its own heading', () => {
  // A pattern that stops matching would make every test below pass over nothing.
  expect(recipes.map((r) => r.heading)).toEqual(headings);
  expect(recipes.length).toBeGreaterThanOrEqual(7);
});

test('the cascade recipe is examples/cascade.Jenkinsfile, so the file CI checks is the one the page shows', () => {
  expect(recipes[0].code).toBe(readFileSync(path.join(repo, 'examples/cascade.Jenkinsfile'), 'utf8'));
});

for (const { heading: title, code } of recipes) {
  test(`recipe "${title}": the checker finds nothing, the form mounts under CSP and does what the page says`, async ({ page }) => {
    expect(await checkSource(code)).toEqual([]);
    const interact = interactions[title];
    expect(interact, `no interaction is written for "${title}"`).toBeTruthy();

    const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-cookbook-'));
    writeFileSync(path.join(dir, 'Jenkinsfile'), code);
    const logged = [];
    const preview = await startPreview({
      port: 0, target: path.join(dir, 'Jenkinsfile'), data: path.join(repo, 'examples/preview-data.json'),
      log: { log() {}, error: (m) => logged.push(m) },
    });
    const problems = [];
    page.on('console', (m) => { if (m.type() === 'error') problems.push(m.text()); });
    page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`));
    await page.addInitScript(() => {
      document.addEventListener('securitypolicyviolation', (e) => console.error(`CSP ${e.violatedDirective} ${e.blockedURI}`));
    });
    try {
      await page.goto(preview.url);
      await expect(page.locator('.preview-findings')).toContainText('No findings.');
      await expect(page.locator('.build-ui-root')).toHaveAttribute('data-mounted', 'true');
      // The form drew itself: the JSON textarea is only the fallback when a form fails.
      await expect(page.locator('textarea.build-ui-value')).toBeHidden();
      // The default is a value the controller accepts, so the first click on Build works.
      await expect(page.locator('.preview-value')).toHaveAttribute('data-valid', 'true');
      await interact(page);
      await expect(page.locator('.preview-csp')).toBeHidden();
      expect(problems, problems.join('\n')).toEqual([]);
      expect(logged, logged.join('\n')).toEqual([]);
    } finally {
      await preview.close();
      rmSync(dir, { recursive: true });
    }
  });
}

test('the branch recipe keeps the current branch in the select, marked, when the list does not have it', async ({ page }) => {
  // Two patterns for one problem: the recipe kept such a branch unmarked, examples/release.Jenkinsfile
  // marked it (round3-author.md). The recipe now marks it as the example does.
  const { code } = recipes.find((r) => r.heading === 'Pick a branch or tag (`gitRefs`)');
  const dir = mkdtempSync(path.join(tmpdir(), 'build-ui-cookbook-'));
  writeFileSync(path.join(dir, 'Jenkinsfile'), code);
  writeFileSync(path.join(dir, 'data.json'), JSON.stringify({ gitRefs: {
    branches: [{ name: 'release/1.4', sha: '9b8c7d6e5f4a3b2c1d0e9f8a7b6c5d4e3f2a1b0c', repository: 'https://git.example.com/app.git' }],
    tags: [], total: { branches: 1, tags: 0 },
  } }));
  const preview = await startPreview({
    port: 0, target: path.join(dir, 'Jenkinsfile'), data: path.join(dir, 'data.json'), log: { log() {}, error() {} },
  });
  try {
    await page.goto(preview.url);
    const select = page.locator('select[name="branch"]');
    await expect(select.locator('option')).toHaveText(['main (not in the list)', 'release/1.4']);
    await expect(select).toHaveValue('main');
    await expect.poll(() => value(page, 'SOURCE')).toEqual({ branch: 'main' });
    // The preview checks x-git-ref against the data file, as the controller checks the repository.
    await expect(panel(page, 'SOURCE')).toHaveAttribute('data-valid', 'false');
    await select.selectOption('release/1.4');
    await expect.poll(() => value(page, 'SOURCE')).toEqual({ branch: 'release/1.4' });
    await expect(select.locator('option')).toHaveText(['release/1.4']);
    await expect(panel(page, 'SOURCE')).toHaveAttribute('data-valid', 'true');
  } finally {
    await preview.close();
    rmSync(dir, { recursive: true });
  }
});

// schema-form's choices in a real browser: labels, choices that depend on another
// field, and choices read by ui.query, each with the value Jenkins would get and
// the controller's verdict on it (the value panel runs the preview's validator).
import { test, expect } from '@playwright/test';
import { AxeBuilder } from '@axe-core/playwright';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { startPreview } from './server.mjs';

let dir;
let preview;
let problems;

async function open(page, { schema, value = {}, data = {} }) {
  dir = mkdtempSync(path.join(tmpdir(), 'build-ui-schema-form-'));
  writeFileSync(path.join(dir, 'Jenkinsfile'),
    `uiParameter(name: 'P', defaultJson: '${JSON.stringify(value)}', schema: '''${JSON.stringify(schema).replaceAll('\\', '\\\\')}''')\n`);
  writeFileSync(path.join(dir, 'data.json'), JSON.stringify(data));
  preview = await startPreview({ port: 0, log: { log() {}, error: (m) => problems.push(m) },
    target: path.join(dir, 'Jenkinsfile'), data: path.join(dir, 'data.json') });
  page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`));
  await page.goto(preview.url);
}

test.beforeEach(() => { problems = []; });
test.afterEach(async () => {
  await preview.close();
  rmSync(dir, { recursive: true });
  expect(problems, problems.join('\n')).toEqual([]);
});

const panel = (page) => page.locator('.preview-value[data-for="P"]');
const sent = (page) => expect.poll(async () => JSON.parse(await page.locator('.preview-json').textContent()));
const accepted = (page) => expect(panel(page)).toHaveAttribute('data-valid', 'true');
const refused = (page, messages) => expect(panel(page).locator('.preview-errors li')).toHaveText(messages);
// The select or text input of a field. By role, because a label's text also holds "(required)", for the eye only.
const field = (page, name) => page.getByRole('combobox', { name, exact: true }).or(page.getByRole('textbox', { name, exact: true }));
const options = (page, name) => field(page, name).locator('option');
async function accessible(page) {
  const { violations } = await new AxeBuilder({ page }).include('.build-ui-root').analyze();
  expect(violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.html).join(' ')}`)).toEqual([]);
}

const environment = { title: 'Environment', oneOf: [{ const: 'dev', title: 'Development' }, { const: 'prod', title: 'Production' }] };

test('oneOf: the select shows the titles and sends the consts, numbers too', async ({ page }) => {
  await open(page, { schema: { type: 'object', required: ['environment'], properties: { environment,
    size: { title: 'Size', oneOf: [{ const: 1, title: 'Small' }, { const: 4 }] },
    zones: { type: 'array', title: 'Zones', items: { oneOf: [{ const: 'a', title: 'Zone A' }, { const: 'b', title: 'Zone B' }] } } } } });
  // Nothing is chosen, so the select says so instead of showing a value that is not sent.
  await expect(options(page, 'Environment')).toHaveText(['Choose…', 'Development', 'Production']);
  await refused(page, ['/environment: Environment is required']);
  await page.getByLabel('Environment').selectOption({ label: 'Production' });
  // The options do not change under a person who is still typing to find theirs.
  await expect(options(page, 'Environment')).toHaveText(['Choose…', 'Development', 'Production']);
  await page.getByLabel('Size').selectOption({ label: '4' });
  await page.getByLabel('Zone B').check();
  await page.getByLabel('Zone A').check();
  await sent(page).toEqual({ environment: 'prod', size: 4, zones: ['a', 'b'] });
  await accepted(page);
  // An optional field that started without a value can go back to none.
  await page.getByLabel('Size').selectOption({ label: '(none)' });
  await sent(page).toEqual({ environment: 'prod', zones: ['a', 'b'] });
  await accessible(page);
});

test('a choice whose condition no longer holds is cleared, said, and not replaced', async ({ page }) => {
  await open(page, { value: { environment: 'prod', cluster: 'p1', features: ['logs', 'canary'] }, schema: { type: 'object',
    required: ['environment', 'cluster', 'ticket'], properties: { environment,
      cluster: { title: 'Cluster', oneOf: [
        { const: 'd1', title: 'Dev 1', 'x-show-if': { environment: 'dev' } },
        { const: 'p1', title: 'Prod 1', 'x-show-if': { environment: 'prod' } },
        { const: 'p2', title: 'Prod 2', 'x-show-if': { environment: 'prod' } }] },
      features: { type: 'array', title: 'Features', items: { oneOf: [{ const: 'logs' }, { const: 'canary', title: 'Canary', 'x-show-if': { environment: 'prod' } }] } },
      ticket: { type: 'string', title: 'Ticket', 'x-show-if': { environment: 'prod' } } } } });
  await expect(options(page, 'Cluster')).toHaveText(['Prod 1', 'Prod 2']);
  await expect(page.getByLabel('Cluster')).toHaveValue('p1');
  await refused(page, ['/ticket: Ticket is required']);
  await page.getByLabel('Ticket').fill('OPS-1');
  await accepted(page);

  await page.getByLabel('Environment').selectOption('dev');
  await expect(options(page, 'Cluster')).toHaveText(['Choose…', 'Dev 1']);
  await expect(page.getByLabel('Cluster')).toHaveValue('');
  await expect(page.getByRole('status').filter({ hasText: '“Prod 1” is not one of these choices, so it was cleared.' })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: '“Canary” is not one of these choices, so it was cleared.' })).toBeVisible();
  await expect(page.getByLabel('Canary')).toHaveCount(0);
  await expect(page.getByLabel('Ticket')).toHaveCount(0);
  await sent(page).toEqual({ environment: 'dev', features: ['logs'] });
  await refused(page, ['/cluster: Cluster is required']);
  await accessible(page);
  await page.getByLabel('Cluster').selectOption('d1');
  await expect(page.getByText('“Prod 1”')).toHaveCount(0);
  await sent(page).toEqual({ environment: 'dev', cluster: 'd1', features: ['logs'] });
  await accepted(page);
});

test('a default that is no choice is not sent, and a list that waits for another field says which', async ({ page }) => {
  await open(page, { value: { cluster: 'gone' }, schema: { type: 'object', properties: { environment,
    cluster: { title: 'Cluster', oneOf: [{ const: 'p1', 'x-show-if': { environment: 'prod' } }] },
    inner: { type: 'object', title: 'Inner', properties: { mode: { title: 'Mode', enum: ['x'] } } } } } });
  await expect(page.getByText('“gone” is not one of these choices, so it was cleared.')).toBeVisible();
  await sent(page).toEqual({});
  await expect(options(page, 'Cluster')).toHaveText(['Choose Environment first']);
  await page.getByLabel('Environment').selectOption('dev');
  await expect(options(page, 'Cluster')).toHaveText(['Nothing to choose']);
  await page.getByLabel('Environment').selectOption('prod');
  await expect(options(page, 'Cluster')).toHaveText(['(none)', 'p1']);
});

const versions = {
  type: 'object', required: ['service', 'version'], properties: {
    service: { title: 'Service', enum: ['api', 'web', 'empty', 'broken', 'odd', 'flat'] },
    version: { type: 'string', title: 'Version', 'x-enum-from': {
      query: 'versions', args: { service: '{service}', limit: 3 }, items: '/list', value: '/name', label: '/title' } },
    channel: { type: 'string', title: 'Channel', 'x-enum-from': { query: 'channels', args: { version: '{version}' } } } } };
const answers = {
  versions: { $cases: [
    { args: { service: 'api' }, answer: { list: [{ name: '2.0', title: '2.0 (latest)' }, { name: '1.0', title: '1.0' }] } },
    { args: { service: 'web' }, answer: { list: [{ name: '9', title: 'nine' }, { name: '8' }, { name: '7' }] } },
    { args: { service: 'empty' }, answer: { list: [] } },
    { args: { service: 'odd' }, answer: { list: [{ title: 'no name' }] } },
    { args: { service: 'flat' }, answer: [{ name: '2.0' }] },
    { args: { service: 'broken' }, $error: 'the registry answered 503' }] },
  channels: ['stable', 'beta'],
};

test('x-enum-from: the arguments follow the other field, and a changed one clears the value at once, down the chain', async ({ page }) => {
  await open(page, { schema: versions, data: answers });
  await expect(options(page, 'Version')).toHaveText(['Choose Service first']);
  await expect(options(page, 'Channel')).toHaveText(['Choose Version first']);
  await page.getByLabel('Service').selectOption('api');
  await expect(options(page, 'Version')).toHaveText(['Choose…', '2.0 (latest)', '1.0']);
  await field(page, 'Version').selectOption('1.0');
  await field(page, 'Channel').selectOption('beta');
  await sent(page).toEqual({ service: 'api', version: '1.0', channel: 'beta' });
  await accepted(page);
  await accessible(page);

  await page.getByLabel('Service').selectOption('web');
  // Before the answer arrives: nobody checks this value later.
  expect(JSON.parse(await page.locator('textarea.build-ui-value').inputValue())).toEqual({ service: 'web' });
  await expect(page.getByText('“1.0” was cleared because Service changed.')).toBeVisible();
  await expect(page.getByText('“beta” was cleared because Version changed.')).toBeVisible();
  await expect(options(page, 'Version')).toHaveText(['Choose…', 'nine', '8', '7']);
  await expect(page.getByText('The list shows the first 3. Type a value that is not in it.')).toBeVisible();
});

test('x-enum-from: a failed, empty or misread list says so and takes a typed value, with the keyboard alone', async ({ page }) => {
  await open(page, { schema: versions, value: { service: 'broken' }, data: answers });
  const version = field(page, 'Version');
  await expect(page.getByText('The choices could not be loaded, so type a value. Reason: the registry answered 503')).toBeVisible();
  await accessible(page);
  // As an attribute "false" is a string, which Preact hands to a boolean property: that turned spell checking on.
  await expect(version).toHaveJSProperty('spellcheck', false);
  await version.fill('3.1');
  await sent(page).toEqual({ service: 'broken', version: '3.1' });
  await accepted(page);
  // Trying again takes the button away, so the focus goes to the field and not to the top of the page.
  await page.getByRole('button', { name: 'Try again to load Version' }).focus();
  await page.keyboard.press('Enter');
  await expect(page.getByText('the registry answered 503')).toBeVisible();
  await expect(version).toBeFocused();
  await expect(version).toHaveValue('3.1');

  await page.getByLabel('Service').selectOption('empty');
  await expect(page.getByText('The list is empty, so type a value.')).toBeVisible();
  await page.getByLabel('Service').selectOption('odd');
  await expect(page.getByText('an entry in the answer of versions has no string at "/name"')).toBeVisible();
  // An administrator who sets List on the data source sends the list alone, and the recipe's "items" then finds nothing.
  await page.getByLabel('Service').selectOption('flat');
  await expect(page.getByText('the answer of versions is the list itself, so leave "items" out of x-enum-from')).toBeVisible();

  await page.getByLabel('Service').selectOption('api');
  await expect(options(page, 'Version')).toHaveCount(3);
  await page.getByRole('button', { name: 'Type a value for Version' }).focus();
  await page.keyboard.press('Enter');
  await expect(version).toBeFocused();
  await page.keyboard.type('0.9');
  await sent(page).toEqual({ service: 'api', version: '0.9' });
  await page.getByRole('button', { name: 'Choose from the list for Version' }).click();
  // The select shows what is sent, also when the list does not have it.
  await expect(options(page, 'Version')).toHaveText(['0.9 (not in the list)', '2.0 (latest)', '1.0']);
  await expect(version).toHaveValue('0.9');
  await sent(page).toEqual({ service: 'api', version: '0.9' });
});

test('x-enum-from: a slow answer shows as loading, and a late one for an old question is not used', async ({ page }) => {
  await open(page, { schema: versions, value: { service: 'api', version: '1.0' }, data: { ...answers, versions: { $cases: [
    { args: { service: 'api' }, $delay: 1500, answer: { list: [{ name: '1.0', title: 'one' }] } }, answers.versions.$cases[1]] } } });
  await expect(field(page, 'Version')).toHaveAccessibleDescription('Loading the choices…');
  // The stored value stays in view meanwhile, and is not called missing before the answer is there.
  await expect(options(page, 'Version')).toHaveText(['1.0']);
  await page.getByLabel('Service').selectOption('web');
  await expect(options(page, 'Version')).toHaveText(['Choose…', 'nine', '8', '7']);
  await page.waitForTimeout(1600);
  await expect(options(page, 'Version')).toHaveText(['Choose…', 'nine', '8', '7']);
});

test('x-enum-from: an answer that counts more entries than it lists says so, also without a limit', async ({ page }) => {
  // gitRefs stops at 200 entries by itself. A person who misses their tag must learn that the list is cut, not that the tag is gone.
  const tag = (args) => ({ type: 'string', title: `Tag ${args.tags}`, 'x-git-ref': 'tag', 'x-enum-from': { query: 'gitRefs', args, items: '/tags', value: '/name' } });
  const tags = (n, total) => ({ branches: [], tags: Array.from({ length: n }, (_, i) => ({ name: `v${i}` })), total: { branches: 7, tags: total } });
  await open(page, { schema: { type: 'object', properties: { cut: tag({ tags: 'cut' }), whole: tag({ tags: 'whole', limit: 3 }) } },
    data: { gitRefs: { $cases: [{ args: { tags: 'cut' }, answer: tags(2, 340) }, { args: { tags: 'whole' }, answer: tags(3, 3) }] } } });
  await expect(options(page, 'Tag cut')).toHaveCount(3);
  await expect(field(page, 'Tag cut')).toHaveAccessibleDescription('The list shows 2 of 340. Type a value that is not in it.');
  // The limit is reached and the total says nothing is missing.
  await expect(options(page, 'Tag whole')).toHaveCount(4);
  await expect(field(page, 'Tag whole')).toHaveAccessibleDescription('');
});

test('x-git-ref alone draws the job\'s refs, filters a long list and keeps the chosen one in it', async ({ page }) => {
  const names = (prefix, n) => Array.from({ length: n }, (_, i) => ({ name: `${prefix}${i}` }));
  await open(page, { value: { ref: 'b1' }, schema: { type: 'object', properties: {
    ref: { type: 'string', title: 'Ref', 'x-git-ref': true }, tag: { type: 'string', title: 'Tag', 'x-git-ref': 'tag' },
    service: { type: 'string', title: 'Service', 'x-git-ref': 'tag', 'x-git-repository': 'service' } } },
  data: { gitRefs: { $cases: [
    // A repository the uiParameter declares, by its name.
    { args: { repository: 'service' }, answer: { branches: [], tags: names('s', 2), total: { branches: 0, tags: 2 } } },
    { answer: { branches: names('b', 15), tags: names('v', 10), total: { branches: 15, tags: 400 } } },
  ] } } });
  await expect(options(page, 'Ref')).toHaveCount(25);
  await expect(options(page, 'Tag')).toHaveText(['(none)', ...names('v', 10).map((r) => r.name)]);
  await expect(options(page, 'Service')).toHaveText(['(none)', 's0', 's1']);
  await expect(page.getByText('The list shows 10 of 400. Type a value that is not in it.')).toBeVisible();
  await page.getByLabel('Filter Ref').fill('V3');
  await expect(options(page, 'Ref')).toHaveText(['b1', 'v3 (tag)']);
  await field(page, 'Ref').selectOption('v3');
  await sent(page).toEqual({ ref: 'v3' });
  await accessible(page);
});

test('on a phone the form keeps its width, however long a branch name, a label or an error is', async ({ page }) => {
  // A select is as wide as its longest option, and a query decides how long that is: one long ref made the page scroll sideways.
  await page.setViewportSize({ width: 360, height: 740 });
  const branch = `feature/ABC-1234-${'keep-the-old-endpoint-'.repeat(5)}until-2027`;
  await open(page, { value: { ref: branch }, data: { gitRefs: { branches: [{ name: branch }], tags: [], total: { branches: 1, tags: 0 } }, broken: { $error: branch } },
    schema: { type: 'object', properties: {
      ref: { type: 'string', title: 'Ref', 'x-git-ref': 'branch' },
      broken: { type: 'string', title: 'Broken', description: branch, 'x-enum-from': { query: 'broken' } },
      zones: { type: 'array', title: 'Zones', items: { oneOf: [{ const: branch }] } },
      inner: { type: 'object', title: 'Inner', properties: { mode: { title: 'Mode', oneOf: [{ const: 'a', title: branch }] } } } } } });
  await expect(options(page, 'Ref')).toHaveText([branch]);
  await expect(page.getByText('The choices could not be loaded')).toBeVisible();
  const outside = () => page.locator('.build-ui-root').evaluate((host) => [...host.shadowRoot.querySelectorAll('.schema-form *')]
    .filter((el) => el.getBoundingClientRect().right > host.getBoundingClientRect().right + 0.5).map((el) => el.localName));
  expect(await outside()).toEqual([]);
});

test('x-enum-from: an entry that is no number is never offered as one', async ({ page }) => {
  // Number('') is 0 and Number(true) is 1: the list offered a replica count that the answer does not hold, and Build sent it.
  const count = (type) => ({ type: 'object', properties: { count: { type, title: 'Count', 'x-enum-from': { query: 'counts', value: '/n' } } } });
  for (const [type, n] of [['integer', ''], ['integer', ' '], ['number', true], ['integer', 1.5], ['integer', 'two']]) {
    await open(page, { schema: count(type), data: { counts: [{ n: 2 }, { n }] } });
    await expect(page.getByText(`an entry in the answer of counts has no ${type} at "/n"`), JSON.stringify(n)).toBeVisible();
    await preview.close();
    rmSync(dir, { recursive: true });
  }
  await open(page, { schema: count('number'), data: { counts: [{ n: 2 }, { n: '1.5' }] } });
  await expect(options(page, 'Count')).toHaveText(['(none)', '2', '1.5']);
  await field(page, 'Count').selectOption('1.5');
  await sent(page).toEqual({ count: 1.5 });
});

test('a boolean that may only be true starts unset, without a note about a value nobody gave', async ({ page }) => {
  await open(page, { schema: { type: 'object', required: ['agree'], properties: { agree: { type: 'boolean', title: 'I agree', enum: [true] } } } });
  await expect(options(page, 'I agree')).toHaveText(['Choose…', 'true']);
  await expect(page.getByText('was cleared')).toHaveCount(0);
  await refused(page, ['/agree: I agree is required']);
  await field(page, 'I agree').selectOption('true');
  await accepted(page);
});

test('a description is read out with its field, for each kind of field and for a group', async ({ page }) => {
  const tag = { type: 'string', 'x-enum-from': { query: 'tags', items: '/tags' } };
  const properties = {
    name: { type: 'string', title: 'Name', description: 'Lower case.' },
    notes: { type: 'string', title: 'Notes', description: 'For the log.', 'x-widget': 'textarea' },
    replicas: { type: 'integer', title: 'Replicas', description: 'One per zone.' },
    dryRun: { type: 'boolean', title: 'Dry run', description: 'Changes nothing.' },
    environment: { ...environment, description: 'Where it goes.' },
    tag: { ...tag, title: 'Tag', description: 'Newest first.' },
    typed: { ...tag, title: 'Typed', description: 'Type one.', 'x-enum-from': { query: 'none', items: '/tags' } },
    zones: { type: 'array', title: 'Zones', description: 'At least one.', items: { enum: ['a', 'b'] } },
    limits: { type: 'object', title: 'Limits', description: 'Per container.', properties: { cpu: { type: 'number', title: 'CPU' } } },
  };
  await open(page, { schema: { type: 'object', properties }, data: { tags: { tags: ['v1'] }, none: { tags: [] } } });
  for (const name of ['Name', 'Notes', 'Environment', 'Tag']) {
    await expect(field(page, name)).toHaveAccessibleDescription(properties[name.toLowerCase()].description);
  }
  await expect(page.getByRole('spinbutton', { name: 'Replicas' })).toHaveAccessibleDescription('One per zone.');
  await expect(page.getByRole('checkbox', { name: 'Dry run' })).toHaveAccessibleDescription('Changes nothing.');
  await expect(field(page, 'Typed')).toHaveAccessibleDescription('The list is empty, so type a value. Type one.');
  // Swapping the list for the typed input keeps it.
  await page.getByRole('button', { name: 'Type a value for Tag' }).click();
  await expect(page.getByRole('textbox', { name: 'Tag', exact: true })).toHaveAccessibleDescription('Newest first.');
  for (const [name, text] of [['Zones', 'At least one.'], ['Limits', 'Per container.']]) {
    await expect(page.getByRole('group', { name })).toHaveAccessibleDescription(text);
  }
  // A field without one says nothing, and points at nothing.
  await expect(page.getByRole('spinbutton', { name: 'CPU' })).not.toHaveAttribute('aria-describedby');
  await accessible(page);
});

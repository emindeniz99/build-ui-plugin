// Logins, crumbs and jobs for the secured suite. The Jenkins behind it has
// security on (jenkins.yaml), so every request here belongs to a user who
// signed in, and a test that wants an anonymous browser makes one itself.
import { test as base, expect } from '@playwright/test';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { pipelineJob, build, groovy } from '../e2e/jenkins.mjs';

export { expect };

const yaml = readFileSync(new URL('./jenkins.yaml', import.meta.url), 'utf8');
// Read from the file Jenkins reads, so the suite and its Jenkins cannot disagree.
const passwords = Object.fromEntries([...yaml.matchAll(/- id: (\S+)\n\s+password: (\S+)/g)].map(([, id, password]) => [id, password]));
/** The URL of the data source `pods` in jenkins.yaml; visible-to.spec.mjs serves it. */
export const podsUrl = new URL(yaml.match(/id: pods\n\s+url: "([^"{]+)/)[1]);

/** Differs on every run: approvals and cached answers of an earlier run stay in a Jenkins that keeps running. */
export const run = Date.now().toString(36);

export const test = base.extend({
  /** `await as('dev')` gives a page of a browser that signed in as that user on Jenkins's login page. */
  as: async ({ browser, baseURL }, use) => {
    const contexts = [];
    await use(async (user) => {
      const context = await browser.newContext({ baseURL });
      contexts.push(context);
      const page = await context.newPage();
      await page.goto('login');
      await page.locator('input[name="j_username"]').fill(user);
      await page.locator('input[name="j_password"]').fill(passwords[user]);
      await page.locator('button[name="Submit"]').click();
      await expect.poll(async () => (await (await page.request.get('whoAmI/api/json')).json()).name, `${user} could not sign in`).toBe(user);
      return page;
    });
    await Promise.all(contexts.map((context) => context.close()));
  },

  /** Requests in an administrator's session, for what must exist before a user opens a page. */
  admin: async ({ as }, use) => use((await as('admin')).request),
});

/** The crumb header Jenkins wants on a POST, for the session `request` holds. */
async function crumb(request) {
  const { crumbRequestField, crumb: value } = await (await request.get('crumbIssuer/api/json')).json();
  return { [crumbRequestField]: value };
}

/** The content key Jenkins serves a module under: `build-ui/<key>`. */
export const keyOf = (module) => `${createHash('sha256').update(module).digest('hex')}.mjs`;

/** A job whose form is one `runtime: 'none'` module. `fields` are more uiParameter fields, each ending in a comma. */
export async function formJob(admin, name, module, fields = '') {
  await pipelineJob(admin, name, `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'none', ${fields} module: '''${module}''') }
      stages { stage('s') { steps { echo "CFG=\${params.CFG}" } } } }`);
  await build(admin, name); // the first run registers the parameter
}

/**
 * A job whose build page has a panel that runs each of `queries` (name to
 * [provider, args]) with `ui.query` and prints what came back. Job/Read is
 * enough to open a build page, so this is how someone who may not build runs
 * a form's queries. Returns the build's number.
 */
export async function probeJob(admin, name, queries) {
  await pipelineJob(admin, name, `
    uiPanel title: 'Probe', runtime: 'none', data: '${JSON.stringify(queries)}', module: '''export default async function mount({ root, ui }) {
      const out = {}
      for (const [name, [id, args]] of Object.entries(ui.value)) {
        try { out[name] = { answer: await ui.query(id, args) } } catch (e) { out[name] = { error: e.message } }
      }
      root.textContent = JSON.stringify(out)
      root.dataset.done = "true"
    }'''`);
  return build(admin, name);
}

/** Opens the build page of a probeJob as the page's user; returns each query's `{ answer }` or `{ error }`. */
export async function probe(page, name, number) {
  await page.goto(`job/${name}/${number}/`);
  const root = page.locator('.build-ui-container[data-done="true"]');
  await expect(root).toBeVisible();
  return JSON.parse(await root.textContent());
}

/** Creates (or replaces) a folder that only `readers` and administrators can read: it inherits nothing from the global matrix. */
export async function closedFolder(admin, name, readers) {
  const xml = `<com.cloudbees.hudson.plugins.folder.Folder plugin="cloudbees-folder"><properties>
    <com.cloudbees.hudson.plugins.folder.properties.AuthorizationMatrixProperty plugin="matrix-auth">
      <inheritanceStrategy class="org.jenkinsci.plugins.matrixauth.inheritance.NonInheritingStrategy"/>
      ${readers.map((user) => `<permission>USER:hudson.model.Item.Read:${user}</permission>`).join('')}
    </com.cloudbees.hudson.plugins.folder.properties.AuthorizationMatrixProperty></properties></com.cloudbees.hudson.plugins.folder.Folder>`;
  const headers = { 'Content-Type': 'application/xml', ...(await crumb(admin)) };
  await admin.post(`job/${name}/doDelete`, { headers, maxRedirects: 0 });
  const res = await admin.post(`createItem?name=${encodeURIComponent(name)}`, { headers, data: xml });
  expect(res.ok(), `createItem ${name}: ${res.status()} ${await res.text()}`).toBeTruthy();
}

/** Sets "Require approval of form code" (Manage Jenkins » System » Build UI). */
export async function requireApproval(admin, on) {
  await groovy(admin, `io.jenkins.plugins.buildui.BuildUiConfiguration.get().requireApproval = ${Boolean(on)}`);
}

/** Records what a page's browser receives from now on; `bodies()` resolves to every response text. */
export function received(page) {
  const urls = [];
  const texts = [];
  page.on('response', (response) => {
    urls.push(response.url());
    // A redirect has no body to read.
    texts.push(response.text().catch(() => ''));
  });
  return { urls, bodies: () => Promise.all(texts) };
}

// The Test button of a data source and an ArgoCD server on Jenkins's System
// page. Jenkins's own script collects the fields the button names, so only a
// browser shows whether it finds them.
import { createServer } from 'node:http';
import { test, expect } from '@playwright/test';
import { groovy } from './jenkins.mjs';

let upstream;
const asked = [];

test.beforeAll(async () => {
  upstream = createServer((req, res) => {
    let body = '';
    req.on('data', (part) => { body += part; });
    req.on('end', () => {
      asked.push(`${req.method} ${req.url} ${body}`);
      res.setHeader('Content-Type', 'application/json');
      if (req.url.startsWith('/api/v1/applications/')) {
        return res.end('{"metadata":{"name":"web"},"status":{"health":{"status":"Healthy"}}}');
      }
      return res.end('{"items":[{"name":"<b>web-1</b>","token":"hunter2"},{"name":"web-2"}]}');
    });
  });
  await new Promise((ready) => { upstream.listen(0, '127.0.0.1', ready); });
});

test.afterAll(async ({ playwright, baseURL }) => {
  const request = await playwright.request.newContext({ baseURL });
  await groovy(request, `
    def c = io.jenkins.plugins.buildui.BuildUiConfiguration.get()
    c.dataSources = []
    c.argoCdServers = []`);
  await request.dispose();
  upstream.close();
});

test('the Test button shows what a form would get from the values on the page, before they are saved', async ({ page, request }) => {
  const at = `http://127.0.0.1:${upstream.address().port}`;
  await groovy(request, `
    import io.jenkins.plugins.buildui.*
    def c = BuildUiConfiguration.get()
    c.argoCdServers = [new ArgoCdServer('prod', '${at}', null)]
    c.dataSources = [new HttpDataSource('first', '${at}/first'), new HttpDataSource('pods', '${at}/{namespace}/pods')]`);
  await page.goto('manage/configure');

  // The second source: the button must take its own block's fields, not the first one's.
  const source = page.locator('[name="dataSources"]').nth(1);
  await source.locator('[name="_.fields"]').fill('name = /name');
  await source.locator('[name="_.items"]').fill('/items');
  await source.locator('[name="_.testArguments"]').fill('namespace = shop');
  await source.getByRole('button', { name: 'Test', exact: true }).click();
  const shown = source.locator('.jenkins-validate-button__container__status');
  await expect(shown).toContainText(/It answered HTTP 200 in \d+ ms\. A form gets a list of 2 entries/);
  await expect(shown.locator('pre')).toContainText('{"name":"<b>web-1</b>"}');
  await expect(shown).not.toContainText('hunter2');
  expect(asked).toEqual(['GET /shop/pods ']);

  await source.locator('[name="_.testArguments"]').fill('');
  await source.getByRole('button', { name: 'Test', exact: true }).click();
  await expect(shown).toContainText('Give namespace a value under Test arguments');
  expect(asked).toHaveLength(1);

  const server = page.locator('[name="argoCdServers"]').first();
  await server.locator('[name="_.testApplication"]').fill('web');
  await server.getByRole('button', { name: 'Test', exact: true }).click();
  await expect(server.locator('.jenkins-validate-button__container__status')).toContainText('"health" : "Healthy"');
  expect(asked.slice(1)).toEqual(['GET /api/v1/applications/web ']);
});

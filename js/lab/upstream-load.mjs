// How many calls one form can make Jenkins send to a data source: a form
// that walks argument values in a loop, on one open page, against a local
// upstream that counts. Start Jenkins with `mvn hpi:run` (security off).
// It replaces the instance's data sources and leaves them so.
// Run: node js/lab/upstream-load.mjs [callsPerMinute]
import { chromium } from '@playwright/test';
import { createServer } from 'node:http';
import { build, groovy, pipelineJob } from '../e2e/jenkins.mjs';

const baseURL = process.env.JENKINS_URL ?? 'http://127.0.0.1:8080/jenkins/';
const limit = Number(process.argv[2] ?? 0);
const SECONDS = 10;

const calls = { walked: 0, other: 0 };
let delay = 0;
const upstream = createServer((req, res) => {
  calls[req.url.startsWith('/walked') ? 'walked' : 'other']++;
  setTimeout(() => res.setHeader('Content-Type', 'application/json').end('{"name":"web"}'), delay);
}).listen(0, '127.0.0.1');
await new Promise((ready) => upstream.on('listening', ready));
const at = `http://127.0.0.1:${upstream.address().port}`;

const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_EXECUTABLE_PATH });
const context = await browser.newContext({ baseURL });
await groovy(context.request, `
import io.jenkins.plugins.buildui.*
def walked = new HttpDataSource('walked', '${at}/walked/{n}')
if (${limit}) { walked.callsPerMinute = ${limit} }
BuildUiConfiguration.get().dataSources = [walked, new HttpDataSource('other', '${at}/other/{n}')]`);
await pipelineJob(context.request, 'upstream-load', `pipeline { agent none
  parameters { uiParameter(name: 'LOAD', runtime: 'none', module: '''
export default function mount({ root, ui }) {
  window.asked = { ok: 0, refused: 0, last: "" }
  let n = 0
  const walk = async () => {
    while (!ui.signal?.aborted) {
      try { await ui.query("walked", { n: String(Date.now()) + "-" + n++ }); window.asked.ok++ }
      catch (e) { window.asked.refused++; window.asked.last = e.message }
    }
  }
  for (let i = 0; i < 50; i++) walk()
}''') }
  stages { stage('s') { steps { echo 'ok' } } } }`);
await build(context.request, 'upstream-load');

for (delay of [0, 200]) {
  const page = await context.newPage();
  calls.walked = 0;
  await page.goto('job/upstream-load/build?delay=0sec');
  await page.waitForFunction(() => window.asked);
  const other = await context.request.get(`build-ui/query/other?args=${encodeURIComponent(JSON.stringify({ n: `d${delay}` }))}`);
  await page.waitForTimeout(SECONDS * 1000);
  const { ok, refused, last } = await page.evaluate(() => window.asked);
  console.log(`upstream answers after ${delay} ms: ${calls.walked} upstream calls in ${SECONDS} s from one page`
    + ` (${ok} answered, ${refused} refused${last ? `, last: ${last}` : ''}); another source meanwhile: HTTP ${other.status()}`);
  await page.close();
}
await browser.close();
upstream.close();

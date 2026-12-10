// Does a browser keep the scripts of a sandboxed form, so a second load asks with If-None-Match?
// Starts its own server and drives one engine. Run: node js/lab/cache-probe.mjs [chromium|firefox|webkit]
//
// The page loads /control.js itself and puts a frame in srcdoc, as host.js does. The frame loads /boot.js,
// which imports /runtime.js, both served as SandboxAction serves them (ETag, no-cache, CORS for all),
// and /immutable.js, served to be kept for a year. Three loads: the first, a reload, a new navigation.
import http from 'node:http';
import crypto from 'node:crypto';
import * as playwright from '@playwright/test';

const engine = process.argv[2] || 'chromium';
const CSP = "base-uri 'none'; default-src 'self'; form-action 'self'; frame-ancestors 'self'; img-src 'self' data:;"
  + " script-src 'report-sample' 'self' usage.jenkins.io; style-src 'report-sample' 'self' 'unsafe-inline'";
const FILES = {
  '/control.js': 'export default 1;',
  '/boot.js': "import('./runtime.js').then(() => parent.postMessage('loaded', '*'), (e) => parent.postMessage(String(e), '*'));",
  '/runtime.js': `export default 1; // ${'x'.repeat(20_000)}`,
  '/immutable.js': 'export default 1;',
};
const PARENT = `import '/control.js';
  window.results = [];
  addEventListener('message', (e) => window.results.push(e.data));
  const f = document.createElement('iframe');
  f.setAttribute('sandbox', 'allow-scripts');
  f.srcdoc = '<!doctype html>' + ['boot', 'immutable'].map((n) => '<script type="module" src="' + location.origin + '/' + n + '.js"><\\/script>').join('');
  document.body.append(f);`;
const seen = [];

const server = http.createServer((req, res) => {
  const { pathname } = new URL(req.url, 'http://lab');
  if (pathname === '/') {
    res.writeHead(200, { 'content-type': 'text/html', 'content-security-policy': CSP });
    res.end('<!doctype html><title>cache probe</title><script type="module" src="/parent.mjs"></script>');
    return;
  }
  if (pathname === '/parent.mjs') { res.writeHead(200, { 'content-type': 'text/javascript' }); res.end(PARENT); return; }
  const body = FILES[pathname];
  if (!body) { res.writeHead(404); res.end(); return; }
  const tag = `"${crypto.createHash('sha256').update(body).digest('hex')}"`;
  const known = req.headers['if-none-match'];
  const hit = known !== undefined && known.includes(tag);
  const headers = { etag: tag, 'access-control-allow-origin': '*',
    'cache-control': pathname === '/immutable.js' ? 'public, max-age=31536000, immutable' : 'no-cache' };
  seen.push(`${hit ? 304 : 200} ${pathname} origin=${req.headers.origin ?? '-'} if-none-match=${known ? 'sent' : 'none'}`);
  if (hit) { res.writeHead(304, headers); res.end(); return; }
  res.writeHead(200, { ...headers, 'content-type': 'text/javascript;charset=UTF-8' });
  res.end(body);
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const origin = `http://127.0.0.1:${server.address().port}`;

const executablePath = engine === 'chromium' ? process.env.CHROMIUM_EXECUTABLE_PATH : undefined;
const browser = await playwright[engine].launch({ executablePath });
console.log(`=== cache probe: ${engine} ${browser.version()}`);
const page = await browser.newPage();
for (const step of ['first load', 'reload', 'new navigation']) {
  seen.length = 0;
  await (step === 'reload' ? page.reload() : page.goto(`${origin}/`));
  await page.waitForFunction(() => window.results?.length > 0);
  const results = await page.evaluate(() => window.results);
  console.log(`--- ${step}: frame says ${JSON.stringify(results)}; a file with no line below came from the cache without a request`);
  for (const line of seen) console.log(line);
}
await browser.close();
server.close();

// Does Jenkins's CSP stop a form from sending WebRTC traffic to a host the
// form picks? Serves pages on 127.0.0.1:4331: /page runs the probe script
// under Jenkins's header, /frame runs it in <iframe sandbox="allow-scripts">
// with srcdoc, as host.js builds a sandboxed form's frame, and /no-csp runs it
// with no policy, as a control: an engine that sends nothing there does not
// send to this address at all, whatever the policy. A UDP listener on
// 127.0.0.1:3478 stands in for a STUN server the form's author controls; a
// packet arriving there means the channel is open. Each line also counts the
// ICE candidates the page gathered and any script error.
// Run: node js/lab/webrtc-probe.mjs [chromium|firefox|webkit]
// (CHROMIUM_EXECUTABLE_PATH picks a Chromium build, as in the e2e config.)
import http from 'node:http';
import dgram from 'node:dgram';
import * as playwright from '@playwright/test';

const engine = process.argv[2] || 'chromium';
// Jenkins 2.541's header without report-uri; this probe reads packets, not reports.
const CSP = "base-uri 'none'; default-src 'self'; form-action 'self'; frame-ancestors 'self'; img-src 'self' data:;"
  + " script-src 'report-sample' 'self' usage.jenkins.io; style-src 'report-sample' 'self' 'unsafe-inline'";

const packets = [];
const udp = dgram.createSocket('udp4');
udp.on('message', (msg) => packets.push(msg.length));
await new Promise((resolve) => udp.bind(3478, '127.0.0.1', resolve));

const PROBE = `
const pc = new RTCPeerConnection({ iceServers: [{ urls: 'stun:127.0.0.1:3478' }] });
pc.onicecandidate = (e) => { if (e.candidate) console.log('ice-candidate ' + e.candidate.type); };
pc.createDataChannel('probe');
pc.createOffer().then((offer) => pc.setLocalDescription(offer));
`;
const PAGE = '<!doctype html><title>page</title><script src="/probe.js"></script>';
const PAGES = {
  '/page': PAGE,
  '/frame': '<!doctype html><title>frame</title>'
    + '<iframe sandbox="allow-scripts" srcdoc="&lt;script src=&quot;/probe.js&quot;&gt;&lt;/script&gt;"></iframe>',
  '/no-csp': PAGE,
};
const server = http.createServer((req, res) => {
  if (req.url === '/probe.js') {
    res.writeHead(200, { 'Content-Type': 'text/javascript' }).end(PROBE);
  } else if (PAGES[req.url]) {
    const headers = { 'Content-Type': 'text/html' };
    if (req.url !== '/no-csp') headers['Content-Security-Policy'] = CSP;
    res.writeHead(200, headers).end(PAGES[req.url]);
  } else {
    res.writeHead(404).end();
  }
});
await new Promise((resolve) => server.listen(4331, '127.0.0.1', resolve));

const executablePath = engine === 'chromium' ? process.env.CHROMIUM_EXECUTABLE_PATH : undefined;
const browser = await playwright[engine].launch(executablePath ? { executablePath } : {});
console.log(`${engine} ${browser.version()}`);
for (const path of Object.keys(PAGES)) {
  packets.length = 0;
  const page = await browser.newPage();
  const errors = [];
  const candidates = [];
  page.on('console', (m) => {
    if (m.text().startsWith('ice-candidate ')) candidates.push(m.text().slice(14));
    else if (m.type() === 'error' && !m.text().includes('404')) errors.push(m.text());
  });
  page.on('pageerror', (e) => errors.push(`pageerror: ${e.message}`));
  await page.goto(`http://127.0.0.1:4331${path}`);
  await page.waitForTimeout(3000);
  console.log(`${path}: ${packets.length} STUN packet(s) arrived; ICE candidates: ${candidates.join(',') || 'none'};`
    + ` errors: ${errors.length ? errors.join(' | ') : 'none'}`);
  await page.close();
}
await browser.close();
server.close();
udp.close();

// Does Jenkins's CSP stop a form from sending WebRTC traffic to a host the
// form picks? Serves two pages with Jenkins's header on 127.0.0.1:4331: one
// runs the probe script itself, one runs it in <iframe sandbox="allow-scripts">
// with srcdoc, as host.js builds a sandboxed form's frame. A UDP listener on
// 127.0.0.1:3478 stands in for a STUN server the form's author controls; a
// packet arriving there means the channel is open.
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
pc.createDataChannel('probe');
pc.createOffer().then((offer) => pc.setLocalDescription(offer));
`;
const PAGES = {
  '/page': '<!doctype html><title>page</title><script src="/probe.js"></script>',
  '/frame': '<!doctype html><title>frame</title>'
    + '<iframe sandbox="allow-scripts" srcdoc="&lt;script src=&quot;/probe.js&quot;&gt;&lt;/script&gt;"></iframe>',
};
const server = http.createServer((req, res) => {
  if (req.url === '/probe.js') {
    res.writeHead(200, { 'Content-Type': 'text/javascript' }).end(PROBE);
  } else if (PAGES[req.url]) {
    res.writeHead(200, { 'Content-Type': 'text/html', 'Content-Security-Policy': CSP }).end(PAGES[req.url]);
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
  page.on('console', (m) => { if (m.type() === 'error' && !m.text().includes('404')) errors.push(m.text()); });
  await page.goto(`http://127.0.0.1:4331${path}`);
  await page.waitForTimeout(3000);
  console.log(`${path}: ${packets.length} STUN packet(s) arrived; console errors: ${errors.length ? errors.join(' | ') : 'none'}`);
  await page.close();
}
await browser.close();
server.close();
udp.close();

// Temporary probe for F1 (debug branch only, never merged): what each engine does when Tab
// moves focus to a field behind Jenkins's sticky Build bar.
import { test } from '@playwright/test';
import { pipelineJob, build } from './jenkins.mjs';

test('probe sticky bar', async ({ page, request, browserName }) => {
  const fields = 7;
  const properties = Object.fromEntries(Array.from({ length: fields }, (_, i) => [`f${i + 1}`, { type: 'string', title: `Field ${i + 1}` }]));
  await pipelineJob(request, 'focus-probe', `
    pipeline { agent none
      parameters { uiParameter(name: 'CFG', runtime: 'schema-form', schema: '${JSON.stringify({ type: 'object', properties })}') }
      stages { stage('s') { steps { echo 'ok' } } } }`);
  await build(request, 'focus-probe');
  await page.goto('job/focus-probe/build?delay=0sec');
  await page.getByLabel('Field 1', { exact: true }).focus();
  const info = await page.evaluate(() => {
    const bar = document.getElementById('bottom-sticker');
    const cs = bar && getComputedStyle(bar);
    const host = document.querySelector('.build-ui-root');
    window.__log = [];
    const rec = (phase) => (e) => {
      const t = e.composedPath()[0];
      const r = t.getBoundingClientRect();
      const b = bar && bar.getBoundingClientRect();
      let fv = null; try { fv = t.matches(':focus-visible'); } catch (x) { fv = String(x); }
      window.__log.push({ phase, type: e.type, tag: t.tagName, label: t.id || t.name, fv, y: scrollY, top: Math.round(r.top), bottom: Math.round(r.bottom), barTop: b && Math.round(b.top) });
    };
    const safe = (f) => (e) => { try { f(e); } catch (x) { window.__log.push({ err: String(x) }); } };
    const tag = (phase) => (e) => window.__log.push({ phase, type: e.type, composed: e.composed, bubbles: e.bubbles, path: e.composedPath().length, tgt: e.target && e.target.tagName });
    for (const type of ['focus', 'focusin', 'keydown']) {
      window.addEventListener(type, safe(tag('win-capture')), true);
      host.addEventListener(type, safe(tag('host')));
      host.shadowRoot.addEventListener(type, safe(tag('shadow')), true);
    }
    document.addEventListener('focusin', safe(rec('doc-capture')), true);
    window.addEventListener('focusin', safe(rec('win-bubble')));
    addEventListener('scroll', () => window.__log.push({ phase: 'scroll', y: scrollY }));
    return {
      bar: !!bar, barPos: cs && cs.position, barBottom: cs && cs.bottom, barRect: bar && JSON.stringify(bar.getBoundingClientRect()),
      barParent: bar && bar.parentElement && (bar.parentElement.tagName + '#' + bar.parentElement.id + '.' + bar.parentElement.className),
      htmlScroll: getComputedStyle(document.documentElement).scrollBehavior, inner: innerHeight, scrollEl: document.scrollingElement.tagName,
      bodyOverflow: getComputedStyle(document.body).overflow, hostTag: host && host.tagName, hostParent: host && host.parentElement.className,
      hostIsRoot: host && !!host.shadowRoot,
    };
  });
  console.log(`PROBE ${browserName} page ${JSON.stringify(info)}`);
  for (let i = 1; i <= fields; i++) {
    await page.keyboard.press('Tab');
    await page.waitForTimeout(400);
    const after = await page.evaluate(() => {
      const host = document.querySelector('.build-ui-root');
      const a = host.shadowRoot.activeElement;
      const r = a.getBoundingClientRect();
      const hit = document.elementFromPoint(r.left + r.width / 2, r.bottom - 2);
      const log = window.__log; window.__log = [];
      return { y: scrollY, active: a.id || a.name || a.tagName, top: Math.round(r.top), bottom: Math.round(r.bottom), hit: hit && (hit.tagName + '#' + hit.id + '.' + String(hit.className).slice(0, 40)), log };
    });
    console.log(`PROBE ${browserName} tab${i} ${JSON.stringify(after)}`);
  }
});

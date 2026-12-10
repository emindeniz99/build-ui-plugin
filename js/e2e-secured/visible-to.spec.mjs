// A data source whose "Visible to" names a folder answers only people who
// can read that folder. The day a platform team adds a source for one team's
// form, nobody else may read that team's data, or learn that the source
// exists. VisibleToTest checks the endpoint; here two signed-in browsers run
// the same panel.
import { createServer } from 'node:http';
import { test, expect, run, podsUrl, closedFolder, probeJob, probe } from './secured.mjs';

/** Paths the upstream server was asked for. */
const asked = [];
let upstream;

test.beforeAll(async () => {
  upstream = createServer((req, res) => {
    asked.push(req.url);
    res.writeHead(200, { 'Content-Type': 'application/json' }).end('{"pods":["web-1"]}');
  });
  await new Promise((resolve, reject) => upstream.once('error', reject).listen(Number(podsUrl.port), podsUrl.hostname, resolve));
});

test.afterAll(() => new Promise((resolve) => upstream.close(resolve)));

test('a source visible to a folder answers its readers, and for everyone else it does not exist', async ({ admin, as }) => {
  // jenkins.yaml makes the source `pods` visible to team-a. dev reads the folder; viewer reads every
  // job outside it; outsider reads no job at all.
  await closedFolder(admin, 'team-a', ['dev']);
  // A namespace of this run, so the answer is not in the source's cache yet.
  const namespace = `web-${run}`;
  const number = await probeJob(admin, 'secured-sources', {
    pods: ['pods', { namespace }],
    missing: ['nothing', { namespace }],
    list: ['dataSources', {}],
  });

  const member = await probe(await as('dev'), 'secured-sources', number);
  expect(member.pods).toEqual({ answer: { pods: ['web-1'] } });
  expect(member.list.answer.providers).toContain('pods');
  expect(asked.filter((path) => path.includes(namespace))).toHaveLength(1);

  // dev's answer is in the cache now. The check has to come first, or viewer reads it from there.
  const viewer = await as('viewer');
  const status = {};
  viewer.on('response', (response) => {
    const id = response.url().match(/\/build-ui\/query\/(\w+)/)?.[1];
    if (id) status[id] = response.status();
  });
  const other = await probe(viewer, 'secured-sources', number);
  expect(other.missing.error).toContain("'nothing'");
  expect(other.pods.error, 'a hidden source must answer like a missing one').toBe(other.missing.error.replace('nothing', 'pods'));
  expect(status.pods).toBe(status.nothing);
  expect(other.list.answer.providers).not.toContain('pods');
  expect(other.list.answer.providers, 'the list still names what the viewer may query').toContain('jenkinsRuns');

  // outsider can open no build page, so their browser asks the endpoint itself.
  const outsider = await as('outsider');
  const query = (id) => outsider.request.get(`build-ui/query/${id}?args=${encodeURIComponent(JSON.stringify({ namespace }))}`);
  expect(await (await query('pods')).text()).toBe((await (await query('nothing')).text()).replace('nothing', 'pods'));
  expect(await (await outsider.request.get('build-ui/query/dataSources')).text()).not.toContain('pods');

  expect(asked.filter((path) => path.includes(namespace)), 'a refused viewer must not reach the other server').toHaveLength(1);
});

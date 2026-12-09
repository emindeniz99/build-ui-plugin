// Configures two data sources against public demo servers (a GraphQL API
// and Prometheus) in a running `mvn hpi:run` (security off) and asks each
// through /build-ui/query, as a form would. When the JVM has https.proxyHost
// set, Jenkins's proxy settings are set to it first, so the requests take
// Jenkins's own proxy path. It replaces the instance's data sources.
// Run: node js/lab/real-sources.mjs
import { request as pwRequest } from '@playwright/test';

const base = 'http://127.0.0.1:8080/jenkins/';
const api = await pwRequest.newContext({ baseURL: base });
async function crumb() {
  const res = await api.get('crumbIssuer/api/json');
  if (!res.ok()) return {};
  const j = await res.json();
  return { [j.crumbRequestField]: j.crumb };
}
async function groovy(script) {
  const res = await api.post('scriptText', { headers: await crumb(), form: { script } });
  return res.text();
}

console.log(await groovy(`
import io.jenkins.plugins.buildui.*
def j = jenkins.model.Jenkins.get()
def host = System.getProperty('https.proxyHost'), port = System.getProperty('https.proxyPort')
if (host) { j.proxy = new hudson.ProxyConfiguration(host, port as int); j.save() }
def gql = new HttpDataSource('countries', 'https://countries.trevorblades.com/graphql')
gql.method = HttpDataSource.Method.POST
gql.body = '{"query": "query($code: ID!) { country(code: $code) { name capital currency } }", "variables": {"code": "{code}"}}'
gql.patterns = 'code = [A-Z]{2}'
gql.fields = 'name = /data/country/name\\ncapital = /data/country/capital\\ncurrency = /data/country/currency'
def prom = new HttpDataSource('prom', 'https://prometheus.demo.prometheus.io/api/v1/query?query={metric}')
prom.patterns = 'metric = [a-z_]{1,40}'
prom.items = '/data/result'
prom.fields = 'job = /metric/job\\ninstance = /metric/instance\\nvalue = /value/1'
def c = BuildUiConfiguration.get()
c.dataSources = [gql, prom]
c.save()
println "proxy=" + (host ? host + ':' + port : 'none') + " sources=" + c.dataSources*.id
`));

for (const [id, args] of [['countries', { code: 'TR' }], ['countries', { code: 'tr' }], ['prom', { metric: 'up' }]]) {
  const t0 = Date.now();
  const res = await api.get(`build-ui/query/${id}?args=${encodeURIComponent(JSON.stringify(args))}`);
  const body = await res.text();
  console.log(`${id} ${JSON.stringify(args)} -> ${res.status()} in ${Date.now() - t0} ms: ${body.slice(0, 300)}`);
}
// A second ask inside cacheSeconds comes from the cache.
const t1 = Date.now();
const again = await api.get(`build-ui/query/countries?args=${encodeURIComponent(JSON.stringify({ code: 'TR' }))}`);
console.log(`countries again -> ${again.status()} in ${Date.now() - t1} ms`);

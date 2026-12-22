# Renderer lab

The same small form written in 15 libraries, served with a strict Content
Security Policy and driven by Playwright. It produced the measurements in
[`../../docs/design.md`](../../docs/design.md), section 6.

```bash
pnpm --dir js install
pnpm --dir js lab                    # serves http://127.0.0.1:4321
node js/lab/run3.mjs                 # all ex-* pages, strict CSP and CSP off
node js/lab/run4.mjs                 # eval probe: enforced, report-only, off
node js/lab/run5.mjs                 # style, import and inline-handler probes
node js/lab/run-compare.mjs          # Preact vs Solid 2 on one complex form
node js/lab/alpine-shadow-probe.mjs  # Alpine lifecycle inside shadow roots
node js/lab/eval-runtime-probe.mjs   # alpine3 and vue3 bundles, enforced and report-only CSP
node js/lab/sandbox-probe.mjs        # what runs in <iframe sandbox="allow-scripts"> under Jenkins's CSP
node js/lab/webrtc-probe.mjs         # whether a page or a sandboxed frame can send WebRTC traffic under Jenkins's CSP
node js/lab/cache-probe.mjs          # whether a browser keeps a sandboxed frame's scripts or downloads them again
```

The last four probes take the engine as an argument (`chromium`, the
default, `firefox` or `webkit`). CI runs the first three of them in every
engine of the browser job; `cache-probe.mjs` has run in Chromium only.

Run these from the repository root.

Three scripts drive a running plugin instead of the lab server. Start
Jenkins with `mvn hpi:run` (security off, port 8080) first:

```bash
node js/lab/readme-shots.mjs . docs/images  # README screenshots; needs the Dark Theme plugin in work/plugins
node js/lab/real-sources.mjs                # replaces the data sources with a public GraphQL API and Prometheus, then queries them
node js/lab/upstream-load.mjs 60            # replaces the data sources, counts the calls one looping form sends to an upstream; the number is callsPerMinute, none without it
```

Open a page by hand at `/page/<name>`, for example `/page/ex-preact-htm`.
Add `?csp=off` to drop the policy or `?csp=report` to send it as
`Content-Security-Policy-Report-Only`.

The lab sends its own policy by default. Set `LAB_CSP` to replay a real one,
such as the header Jenkins sends; the server adds the import map's hash to
`script-src`, because the lab page needs an inline import map and a plugin
page does not.

<!-- build-ui install notes: release.yml puts this file above the release notes of each Release. -->
## Install build-ui {{VERSION}}

build-ui needs Jenkins 2.541.1 or newer.

1. Download `build-ui.hpi` and `build-ui.hpi.sha256` from the assets below,
   and check one against the other: `sha256sum -c build-ui.hpi.sha256`
   prints `build-ui.hpi: OK`.
2. Under *Manage Jenkins* » *Plugins* » *Advanced settings* » *Deploy
   Plugin*, choose `build-ui.hpi` and press *Deploy*. With the required
   plugins already installed, a first install loads without a restart; an
   upgrade takes effect after a restart.

It needs these plugins, at least at these versions. An air-gapped
controller must install the required ones first, or the deploy fails with
"Plugin is missing". An optional plugin that is installed must be at least
at its version, or Jenkins does not load build-ui.

| Plugin | Minimum version | Needed |
|---|---|---|
| `jackson2-api` | `2.22.2-445.vdc613f1d8012` | Required |
| `plain-credentials` | `199.v9f8e1f741799` | Required |
| `script-security` | `1412.v7737b_3405f86` | Required |
| `workflow-step-api` | `724.v538c2362b_dfb_` | Required |
| `git` | `5.10.1` | Optional, for the `gitRefs` data provider |
| `scm-api` | `728.vc30dcf7a_0df5` | Optional, for `formFrom` |
| `workflow-cps` | `4376.v30c8c00684a_3` | Optional, for Pipeline jobs and `formFrom` |
| `workflow-job` | `1571.1580.v18e46842c125` | Optional, for Pipeline jobs and `formFrom` |

Form authors: `build-ui-tools.tar.gz` holds `check`, `preview` and
`typecheck` for Node 22.13 or newer, with no pnpm
([In your own repository](https://github.com/emindeniz99/build-ui-plugin/blob/{{TAG}}/docs/tools.md#in-your-own-repository)).

Before you install, read
[who is trusted with what](https://github.com/emindeniz99/build-ui-plugin/blob/{{TAG}}/docs/security.md);
settings, limits, upgrades and removal are in
[docs/admin.md](https://github.com/emindeniz99/build-ui-plugin/blob/{{TAG}}/docs/admin.md),
and what changed in
[CHANGELOG.md](https://github.com/emindeniz99/build-ui-plugin/blob/{{TAG}}/CHANGELOG.md).

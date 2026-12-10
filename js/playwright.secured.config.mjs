// The plugin's promises about approval, permissions and "Visible to", in a
// browser signed in as real users. The main suite cannot test them: its
// Jenkins has security off, where every permission check passes and
// script-security approves everything. This one needs the Jenkins that
// e2e-secured/jenkins.yaml configures; CONTRIBUTING.md has the command.
// JENKINS_URL defaults to that command's address. BROWSERS picks the
// engines, as in playwright.config.mjs.
import { defineConfig } from '@playwright/test';

const browsers = (process.env.BROWSERS || 'chromium').split(',').map((b) => b.trim()).filter(Boolean);
// CHROMIUM_EXECUTABLE_PATH runs the chromium project on a Chromium this
// Playwright version did not download, for a machine that cannot run
// `playwright install`. CI leaves it unset and uses the matching build.
const chromiumPath = process.env.CHROMIUM_EXECUTABLE_PATH;
const launchOptions = (name) => (name === 'chromium' && chromiumPath ? { launchOptions: { executablePath: chromiumPath } } : {});

export default defineConfig({
  testDir: './e2e-secured',
  timeout: 120_000,
  // The tests change settings of the one Jenkins they share.
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: process.env.JENKINS_URL || 'http://127.0.0.1:8081/jenkins/',
    trace: process.env.CI ? 'retain-on-failure' : 'off',
  },
  projects: browsers.map((name) => ({ name, use: { browserName: name, ...launchOptions(name) } })),
});

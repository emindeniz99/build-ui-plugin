// Installs build-ui.hpi into a clean Jenkins in production mode and uses a
// form there; e2e-install/start-jenkins.mjs starts that Jenkins.
// JENKINS_URL and CHROMIUM_EXECUTABLE_PATH work as in playwright.config.mjs.
import { defineConfig } from '@playwright/test';

const chromiumPath = process.env.CHROMIUM_EXECUTABLE_PATH;

export default defineConfig({
  testDir: './e2e-install',
  timeout: 120_000,
  // The second test needs the plugin that the first one installs.
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: process.env.JENKINS_URL || 'http://127.0.0.1:8082/jenkins/',
    trace: process.env.CI ? 'retain-on-failure' : 'off',
    ...(chromiumPath ? { launchOptions: { executablePath: chromiumPath } } : {}),
  },
  projects: [{ name: 'chromium', use: { browserName: 'chromium' } }],
});

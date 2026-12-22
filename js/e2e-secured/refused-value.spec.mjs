// The controller checks every value, and a value the schema refuses starts
// no build. Here the submit carries a real session and its crumb, so a 403
// cannot stand in for the 400.
import { waitForBuild, consoleText } from '../e2e/jenkins.mjs';
import { test, expect, formJob } from './secured.mjs';

test('a value the schema refuses gets 400 with the reason and starts no build', async ({ admin, as }) => {
  await formJob(admin, 'secured-refused', `export default function mount({ root, ui }) {
  for (const [label, value] of [["Leave out the environment", {}], ["Pick staging", { env: "staging" }]]) {
    const button = document.createElement("button")
    button.type = "button"
    button.textContent = label
    button.addEventListener("click", () => ui.setValue(value))
    root.append(button)
  }
}`, `schema: '{"type":"object","required":["env"],"properties":{"env":{"enum":["dev","staging"]}}}', defaultJson: '{"env":"dev"}',`);

  const dev = await as('dev');
  const build = dev.getByRole('button', { name: 'Build', exact: true });
  await dev.goto('job/secured-refused/build?delay=0sec');
  await dev.getByRole('button', { name: 'Leave out the environment' }).click();
  // The page asks first, with the same session, and says what is wrong (js/e2e/check.spec.mjs). A second press sends it.
  await build.click();
  await expect(dev.locator('.build-ui-error')).toContainText('/env: is required');
  const answer = dev.waitForResponse((response) => response.request().method() === 'POST' && response.url().includes('/job/secured-refused/build'));
  await build.click();
  expect((await answer).status()).toBe(400);
  await expect(dev.locator('body')).toContainText('/env: is required');

  // A refused submit that had started a build would have taken number 2.
  await dev.goto('job/secured-refused/build?delay=0sec');
  await dev.getByRole('button', { name: 'Pick staging' }).click();
  await build.click();
  await waitForBuild(admin, 'secured-refused', 2);
  expect(await consoleText(admin, 'secured-refused', 2)).toContain('CFG={"env":"staging"}');
  expect((await admin.get('job/secured-refused/3/api/json')).status(), 'two submits, one build').toBe(404);
});

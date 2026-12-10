// The "New job page" experiment (Jenkins 2.541 and 2.580 offer it) moves the
// build form into a dialog on the job page. Core fills that dialog lazily and
// loads the scripts in it as classic scripts. An experiment is a setting of a
// user, and the main suite's Jenkins has none, so only this suite can switch
// it on.
import { groovy, waitForBuild, consoleText } from '../e2e/jenkins.mjs';
import { test, expect, run, formJob } from './secured.mjs';

/** Sets dev's experiments, as their own "Experiments" page does. */
const experiments = (admin, flags) => groovy(admin, `hudson.model.User.getById('dev', false)
  .addProperty(new jenkins.model.experimentalflags.UserExperimentalFlagsProperty(${flags}))`);

test('with the "New job page" experiment on, the form mounts in the Build dialog and its value reaches the build', async ({ admin, as }) => {
  await formJob(admin, 'secured-dialog', `export default function mount({ root, ui }) {
  root.innerHTML = "<label>Branch <input></label>"
  root.querySelector("input").addEventListener("input", (e) => ui.setValue({ branch: e.target.value }))
}`);
  await experiments(admin, "['new-job-page.flag': 'true']");
  try {
    const dev = await as('dev');
    await dev.goto('job/secured-dialog/');
    await dev.getByRole('button', { name: 'Build with Parameters' }).click();
    const dialog = dev.getByRole('dialog');
    // Without a mounted form the dialog shows the raw JSON field and says nothing.
    await expect(dialog.locator('.build-ui-root[data-mounted="true"]')).toBeVisible();
    await expect(dialog.locator('textarea.build-ui-value')).toBeHidden();
    await dialog.getByLabel('Branch').fill(`dialog-${run}`);
    await dialog.getByRole('button', { name: 'Build', exact: true }).click();
    await waitForBuild(admin, 'secured-dialog', 2);
    expect(await consoleText(admin, 'secured-dialog', 2)).toContain(`CFG={"branch":"dialog-${run}"}`);
  } finally {
    await experiments(admin, '[:]');
  }
});

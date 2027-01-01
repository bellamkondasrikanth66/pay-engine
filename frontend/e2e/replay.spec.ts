import type { Page } from '@playwright/test';

import type { FakeGateway } from '../src/test/gateway/fakeGateway';
import { open } from './support/pages';
import { expect, test } from './support/test';

const START = '/api/v1/simulations/:id/runs';

const replayOf = (page: Page) => page.getByRole('group', { name: 'Visual replay', exact: true });
const press = (page: Page, name: string) => replayOf(page).getByRole('button', { name, exact: true }).click();

/** Everything that a replay must leave as it is. */
const stateOf = ({ simulations }: FakeGateway) =>
  JSON.stringify([simulations.usedRuns, simulations.runs.map(({ run }) => run)]);

async function openRun(page: Page, gateway: FakeGateway, scenario = 'duplicate-payment') {
  const { id } = gateway.simulations.add(scenario);
  await open(page, `/simulations/${scenario}?run=${id}`);
  await expect(replayOf(page)).toBeVisible();
  return id;
}

test('a replay sends nothing and changes nothing', async ({ page, gateway }) => {
  await open(page, '/simulations/duplicate-payment');
  await page.getByRole('button', { name: /^Run Simulation/ }).click();
  await page.getByRole('button', { name: 'Run now' }).click();
  await expect(replayOf(page)).toBeVisible({ timeout: 10_000 });
  await page.waitForLoadState('networkidle');
  const address = page.url();
  const references = async () => {
    await page.getByRole('tab', { name: 'Execution Details' }).click();
    const buttons = page.getByRole('button', { name: /^Copy / });
    await expect(buttons.first()).toBeVisible();
    const names = await buttons.evaluateAll((found) => found.map((button) => button.ariaLabel));
    await page.getByRole('tab', { name: 'Overview' }).click();
    return names;
  };
  const referencesBefore = await references();
  expect(referencesBefore.length).toBeGreaterThanOrEqual(5);
  const before = stateOf(gateway);

  const requests: string[] = [];
  page.on('request', (request) => requests.push(`${request.method()} ${request.url()}`));
  const replay = replayOf(page);
  await replay.getByText('2x').click();
  for (let time = 0; time < 2; time++) {
    await press(page, 'Play');
    await expect(replay.getByText('Step 8 of 8', { exact: true })).toBeVisible({ timeout: 10_000 });
  }
  await press(page, 'Restart replay');
  await press(page, 'Pause');
  await press(page, 'Play');
  await replay.getByText('0.5x').click();
  await replay.getByText('2x').click();
  await expect(replay.getByText('Step 8 of 8', { exact: true })).toBeVisible({ timeout: 10_000 });

  expect(requests).toEqual([]);
  expect(stateOf(gateway)).toBe(before);
  expect(await references()).toEqual(referencesBefore);
  expect(page.url()).toBe(address);
  expect(gateway.received('POST', START)).toHaveLength(1);

  await page.getByRole('button', { name: /^Run Again/ }).click();
  await expect(page.getByRole('alertdialog')).toBeVisible();
  await page.getByRole('button', { name: 'Cancel' }).click();
  expect(gateway.received('POST', START)).toHaveLength(1);
});

test('a replay can be used with the keyboard alone', async ({ page, gateway }) => {
  await openRun(page, gateway);
  const replay = replayOf(page);
  await page.getByRole('tab', { name: 'Overview' }).focus();
  // The panel of the tab comes first.
  await page.keyboard.press('Tab');
  await page.keyboard.press('Tab');
  await expect(replay.getByRole('button', { name: 'Play', exact: true })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(replay.getByText('Step 1 of 8', { exact: true })).toBeVisible();
  await page.keyboard.press('Space');
  await expect(replay.getByRole('button', { name: 'Play', exact: true })).toBeFocused();
  for (let index = 0; index < 3; index++) {
    await page.keyboard.press('Tab');
  }
  await expect(replay.getByRole('button', { name: 'Next step' })).toBeFocused();
  for (let index = 0; index < 9; index++) {
    await page.keyboard.press('Enter');
  }
  await expect(replay.getByText('Step 8 of 8', { exact: true })).toBeVisible();
  await expect(replay.getByRole('button', { name: 'Next step' })).toBeFocused();
  await page.keyboard.press('Tab');
  await page.keyboard.press('ArrowRight');
  await expect(replay.getByRole('radio', { name: '2x' })).toBeChecked();
});

test('nothing is drawn in motion if that is not wanted', async ({ page, gateway }) => {
  await openRun(page, gateway);
  const moving = page.locator('[data-link] path.text-primary');
  await press(page, 'Next step');
  await expect(moving.first()).toBeAttached();

  await page.emulateMedia({ reducedMotion: 'reduce' });
  await press(page, 'Next step');
  await press(page, 'Next step');
  await expect(replayOf(page).getByText('Step 3 of 8', { exact: true })).toBeVisible();
  await expect(moving).toHaveCount(0);
  await expect(page.locator('[data-node=payment]')).toHaveAttribute('data-tone', 'working');
});

test('a reload, going back and a second tab show the result and not the replay', async ({
  page,
  context,
  gateway,
}) => {
  const id = await openRun(page, gateway);
  const ledger = page.locator('[data-node=ledger]');
  await press(page, 'Play');
  await expect(ledger).toHaveAttribute('data-tone', 'idle');

  const other = await context.newPage();
  await open(other, `/simulations/duplicate-payment?run=${id}`);
  await expect(other.locator('[data-node=ledger]')).toHaveAttribute('data-tone', 'done');
  await expect(replayOf(other).getByText('8 steps')).toBeVisible();
  await other.close();

  await page.reload();
  await expect(ledger).toHaveAttribute('data-tone', 'done');
  await press(page, 'Play');
  await page.getByRole('link', { name: 'Simulation Lab' }).last().click();
  await expect(page.getByRole('heading', { level: 1, name: 'Simulation Lab' })).toBeVisible();
  await page.goBack();
  await expect(ledger).toHaveAttribute('data-tone', 'done');
  await page.goForward();
  await expect(page.getByRole('heading', { level: 1, name: 'Simulation Lab' })).toBeVisible();
  expect(gateway.received('POST', START)).toHaveLength(0);
});

test('another run begins without the replay of the one before', async ({ page, gateway }) => {
  await openRun(page, gateway);
  await press(page, 'Play');
  await page.getByRole('button', { name: /^Run Again/ }).click();
  await page.getByRole('button', { name: 'Run now' }).click();
  await expect(page.getByRole('heading', { name: 'Progress' })).toBeVisible();
  await expect(replayOf(page)).toHaveCount(0);
  await expect(replayOf(page).getByText('8 steps')).toBeVisible({ timeout: 10_000 });
});

test('a reset ends a replay together with its run', async ({ page, gateway }) => {
  const problems: string[] = [];
  page.on('pageerror', ({ message }) => problems.push(message));
  await openRun(page, gateway);
  await press(page, 'Play');
  await page.getByRole('button', { name: /Sandbox/ }).click();
  await page.getByRole('menuitem', { name: 'Reset Demo' }).click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Reset Demo' }).click();
  await expect(replayOf(page)).toHaveCount(0);
  await expect(page.getByRole('region', { name: 'Transaction flow' })).toHaveCount(0);
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  expect(problems).toEqual([]);
});

test('a slow network delays the result, but shows nothing in its place', async ({ page, gateway }) => {
  const { id } = gateway.simulations.add('duplicate-payment');
  let release = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  await page.route(`**/api/v1/simulation-runs/${id}`, async (route) => {
    await held;
    await route.fallback();
  });
  await page.goto(`/simulations/duplicate-payment?run=${id}`);
  await expect(page.getByRole('heading', { level: 1, name: /^Duplicate Payment/ })).toBeVisible();
  await expect(page.getByRole('status', { name: 'Loading' })).toBeVisible();
  await expect(page.getByText('Passed', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('region', { name: 'Expected flow' })).toHaveCount(0);
  release();
  await expect(replayOf(page)).toBeVisible();
});

test('a recording and its replay never look like a run of the visitor', async ({ page, gateway }) => {
  await open(page, '/simulations/lost-response?view=recording');
  await expect(page.getByText('You are looking at an earlier test run')).toBeVisible();
  await expect(page.getByText('Recorded demonstration').first()).toBeVisible();
  const replay = page.getByRole('group', { name: 'Visual replay of the recording' });
  await replay.getByRole('button', { name: 'Play', exact: true }).click();
  await expect(replay.getByText(/^Step 2 of/).first()).toBeVisible();
  await page.getByRole('tab', { name: 'Execution Details' }).click();
  await expect(page.getByText('None, because this is a recording')).toBeVisible();
  expect(gateway.received('POST', START)).toHaveLength(0);
});

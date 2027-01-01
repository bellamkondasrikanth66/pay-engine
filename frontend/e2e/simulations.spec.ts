import { open, PAGES } from './support/pages';
import { expect, test } from './support/test';

const START = '/api/v1/simulations/:id/runs';

test('a simulation runs once, and a reload only shows it again', async ({ page, gateway }) => {
  await open(page, PAGES.simulations);
  const card = page.getByRole('region', { name: 'Duplicate Payment' });
  await card.getByRole('button', { name: /^Run Simulation/ }).click();
  await page.getByRole('button', { name: 'Run now' }).dblclick();
  await expect(page.getByRole('heading', { name: 'Result', exact: true })).toBeVisible({ timeout: 10_000 });
  await expect(
    page.getByRole('region', { name: 'Result' }).getByText('Passed', { exact: true }),
  ).toBeVisible();
  await expect(page.getByRole('row', { name: /^Net change/ })).toContainText('-$100.00');

  await page.reload();
  await expect(page.getByRole('heading', { name: 'Result', exact: true })).toBeVisible();
  await page.goBack();
  await expect(page.getByRole('heading', { level: 1, name: 'Simulation Lab' })).toBeVisible();
  await expect(card.getByRole('link', { name: /^Last result/ })).toContainText('Passed');
  await page.goForward();
  await expect(page.getByRole('heading', { name: 'Result', exact: true })).toBeVisible();
  expect(gateway.received('POST', START)).toHaveLength(1);
});

test('a simulation can be run with the keyboard alone', async ({ page, gateway }) => {
  await open(page, '/simulations/duplicate-payment');
  const button = page.getByRole('button', { name: /^Run Simulation/ });
  await button.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('button', { name: 'Cancel' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(button).toBeFocused();
  await page.keyboard.press('Enter');
  await page.keyboard.press('Tab');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { name: 'Result', exact: true })).toBeVisible({ timeout: 10_000 });
  await expect(page.getByRole('heading', { name: 'Result', exact: true })).toBeFocused();

  await page.getByRole('tab', { name: 'Overview' }).focus();
  await page.keyboard.press('ArrowRight');
  await expect(page.getByRole('tab', { name: 'Execution Details' })).toBeFocused();
  const details = page.getByRole('region', { name: 'Technical references' });
  await expect(details.getByText('Duplicate recognized').first()).toBeVisible();
  const preparation = page.getByRole('button', { name: /^Preparation/ });
  await preparation.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByText('Simulation accounts prepared')).toBeVisible();
  await page.keyboard.press('Space');
  await expect(page.getByText('Simulation accounts prepared')).toBeHidden();
  expect(gateway.received('POST', START)).toHaveLength(1);
});

test('the lab is reached from every navigation', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await open(page, '/');
  const main = page.getByRole('navigation', { name: 'Main' });
  await main.getByRole('link', { name: 'Simulation Lab' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Simulation Lab' })).toBeVisible();

  await page.setViewportSize({ width: 1000, height: 900 });
  await open(page, '/');
  await main.getByRole('button', { name: 'More' }).click();
  await page.getByRole('menuitem', { name: 'Simulation Lab' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Simulation Lab' })).toBeVisible();

  await page.setViewportSize({ width: 390, height: 844 });
  await open(page, '/');
  await page.getByRole('button', { name: 'Open navigation' }).click();
  await page.getByRole('link', { name: 'Simulation Lab' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Simulation Lab' })).toBeVisible();
});

test('the cards use three, two and one columns', async ({ page }) => {
  await open(page, PAGES.simulations);
  for (const [width, columns] of [
    [1440, 3],
    [820, 2],
    [390, 1],
  ] as const) {
    await page.setViewportSize({ width, height: 900 });
    const cards = page.getByRole('list', { name: 'Scenarios' }).locator('> li');
    await expect
      .poll(
        async () =>
          new Set(
            (await cards.all()).length
              ? await cards.evaluateAll((items) =>
                  items.map((item) => Math.round(item.getBoundingClientRect().left)),
                )
              : [],
          ).size,
      )
      .toBe(columns);
  }
});

test('the header fits at every width', async ({ page }) => {
  await open(page, PAGES.simulations);
  for (const width of [900, 960, 1100, 1136, 1180, 1240, 1280, 1366]) {
    await page.setViewportSize({ width, height: 800 });
    const overlap = await page.getByRole('banner').evaluate((header) => {
      const boxes = [...header.querySelectorAll('a, button')]
        .map((element) => element.getBoundingClientRect())
        .filter((box) => box.width > 0)
        .sort((a, b) => a.left - b.left);
      return boxes.some((box, index) => index > 0 && box.left < boxes[index - 1]!.right - 1);
    });
    expect(overlap, `at ${width} pixels`).toBe(false);
  }
});

import { expect, type Locator, type Page, test } from '@playwright/test';

import { seesResult, start } from './runs';
import { Visitor } from './visitor';

/*
 * The pictures of the Simulation Lab in the documentation. They show real runs of a visitor:
 * `SCREENSHOTS=1 ./scripts/test-frontend-with-services.sh`
 */
const LARGE = {
  viewport: { width: 1440, height: 1000 },
  deviceScaleFactor: 1.5,
  reducedMotion: 'reduce',
} as const;

const path = (name: string) => `../docs/frontend/images/simulation-${name}.png`;

/** From the top of one element to the end of another one. The header stays at the top of the page. */
async function save(page: Page, name: string, first: Locator, last = first) {
  await page.evaluate(() => window.scrollTo(0, 0));
  const [start, end] = [(await first.boundingBox())!, (await last.boundingBox())!];
  const clip = {
    x: start.x - 20,
    y: start.y - 20,
    width: Math.max(start.width, end.x + end.width - start.x) + 40,
    height: end.y + end.height - start.y + 40,
  };
  await page.screenshot({ path: path(name), fullPage: true, clip });
}

test('simulation lab', async ({ browser }) => {
  test.setTimeout(240_000);
  const { page } = await Visitor.launch(browser, LARGE);
  const card = (name: string) => page.getByRole('region', { name, exact: true });

  await start(page, 'concurrent-payments');
  await seesResult(page);
  await save(page, 'concurrent', card('Result'), card('Expected and actual'));

  await start(page, 'duplicate-payment');
  await seesResult(page);
  await save(page, 'duplicate', card('Result'), card('Timeline'));
  await save(page, 'balances', card('Balances'));
  await card('Technical details').locator('summary').click();
  await save(page, 'details', card('Technical details'));

  await start(page, 'lost-response');
  await expect(page.getByText('Pending recovery', { exact: true }).first()).toBeVisible({ timeout: 30_000 });
  await expect(page.getByText('Outcome unknown, payment waits for proof')).toBeVisible();
  await save(page, 'recovery', card('Progress'), card('Timeline'));
  await seesResult(page);
  await save(page, 'timeline', card('Timeline'));

  await page.goto('/simulations/service-outage?view=recording');
  await expect(page.getByRole('heading', { name: 'Recorded result' })).toBeVisible();
  await page.getByRole('region', { name: 'Recording' }).evaluate((recording) => {
    recording.previousElementSibling?.scrollIntoView();
    window.scrollBy(0, -90);
  });
  await page.screenshot({ path: path('recording') });

  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme });
    await page.goto('/simulations');
    await expect(page.getByRole('link', { name: /^Last result/ })).toHaveCount(3);
    await page.screenshot({ path: path(colorScheme) });
  }

  await page.emulateMedia({ colorScheme: 'light' });
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole('button', { name: 'Open navigation' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('link', { name: /^Last result/ })).toHaveCount(3);
  await page.evaluate(() => document.fonts.ready);
  await page.screenshot({ path: path('mobile') });
});

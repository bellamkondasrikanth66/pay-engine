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

const MARGIN = 16;

const path = (name: string) => `../docs/frontend/images/simulation-${name}.png`;

/**
 * From the top of one element to the end of the lowest of the others. The window gets as tall as the page,
 * because Chromium resizes it for a moment when it takes a picture of more than the window shows.
 */
async function save(page: Page, name: string, first: Locator, others = first) {
  const size = page.viewportSize()!;
  await page.mouse.move(0, 0);
  const height = await page.evaluate(() => document.documentElement.scrollHeight);
  await page.setViewportSize({ width: size.width, height });
  const start = (await first.boundingBox())!;
  const ends = await others.evaluateAll((list) =>
    list.map((element) => element.getBoundingClientRect()).map(({ right, bottom }) => ({ right, bottom })),
  );
  const clip = {
    x: start.x - MARGIN,
    y: start.y - MARGIN,
    width: Math.max(start.x + start.width, ...ends.map(({ right }) => right)) - start.x + 2 * MARGIN,
    height: Math.max(...ends.map(({ bottom }) => bottom)) - start.y + 2 * MARGIN,
  };
  await page.screenshot({ path: path(name), clip });
  await page.setViewportSize(size);
}

/** From the heading of the page to the end of its last card */
async function savePage(page: Page, name: string) {
  const main = page.getByRole('main');
  await save(page, name, main.getByRole('link', { name: 'Simulation Lab' }), main.locator('section'));
}

const SCENARIOS = [
  'duplicate-payment',
  'concurrent-payments',
  'insufficient-balance',
  'high-value-payment',
  'fraudulent-payment',
  'service-outage',
  'delayed-notification',
  'payment-refund',
  'financial-integrity',
];

test('simulation lab', async ({ browser }) => {
  test.setTimeout(240_000);
  const { page } = await Visitor.launch(browser, LARGE);
  const card = (name: string) => page.getByRole('region', { name, exact: true });
  const openTab = (name: string) => page.getByRole('tab', { name }).click();

  for (const scenario of SCENARIOS) {
    await start(page, scenario);
    await seesResult(page);
    await savePage(page, scenario);
  }

  await page.goto('/simulations/high-value-payment');
  await expect(card('Expected flow')).toBeVisible();
  await savePage(page, 'preview');

  await start(page, 'lost-response');
  await expect(page.getByText('Pending recovery', { exact: true }).first()).toBeVisible({ timeout: 30_000 });
  await expect(card('Transaction flow').getByText('Response lost').first()).toBeVisible();
  await save(page, 'live', card('Progress'), card('Transaction flow'));
  await seesResult(page);
  await savePage(page, 'lost-response');
  await openTab('Execution Details');
  await savePage(page, 'details');
  await openTab('How It Works');
  await savePage(page, 'explanation');

  await openTab('Overview');
  const replay = page.getByRole('group', { name: 'Visual replay' });
  for (let step = 0; step < 4; step++) {
    await replay.getByRole('button', { name: 'Next step' }).click();
  }
  await save(page, 'replay', card('Transaction flow'));
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.reload();
  await expect(replay).toBeVisible();
  await savePage(page, 'result-dark');

  await page.emulateMedia({ colorScheme: 'light' });
  await page.goto('/simulations/service-outage?view=recording');
  await expect(page.getByRole('heading', { name: 'Recorded result' })).toBeVisible();
  await savePage(page, 'recording');

  for (const colorScheme of ['light', 'dark'] as const) {
    await page.emulateMedia({ colorScheme });
    await page.goto('/simulations');
    await expect(page.getByRole('link', { name: /^Last result/ })).toHaveCount(10);
    await page.screenshot({ path: path(colorScheme) });
  }

  await page.emulateMedia({ colorScheme: 'light' });
  const { url } = await page
    .getByRole('link', { name: /^Last result of Lost/ })
    .evaluate((link) => ({ url: (link as HTMLAnchorElement).href }));
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(url);
  await expect(replay).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  await save(page, 'mobile', card('Transaction flow'));
});

import type { Page } from '@playwright/test';

import { fillPayment, open, PAGES } from './support/pages';
import { test } from './support/test';

const FOLDER = '../docs/frontend/images';

/** The pictures in the documentation: `npm run screenshots`. They show the fake gateway's data. */
test.use({ viewport: { width: 1440, height: 1000 }, deviceScaleFactor: 1.5, reducedMotion: 'reduce' });

const save = (page: Page, name: string) => page.screenshot({ path: `${FOLDER}/${name}.png` });

for (const colorScheme of ['light', 'dark'] as const) {
  test(`overview, ${colorScheme}`, async ({ page }) => {
    await page.emulateMedia({ colorScheme });
    await page.setViewportSize({ width: 1800, height: 1180 });
    await open(page, PAGES.overview);
    await save(page, `overview-${colorScheme}`);
  });
}

for (const name of [
  'accounts',
  'payments',
  'payment',
  'ledger',
  'fraud',
  'reconciliation',
  'notifications',
] as const) {
  test(name, async ({ page }) => {
    await open(page, PAGES[name]);
    await save(page, name);
  });
}

test('new payment', async ({ page }) => {
  await open(page, PAGES.payments);
  await fillPayment(page, '1250.50');
  await page.getByRole('button', { name: 'Pay $1,250.50' }).waitFor();
  await save(page, 'new-payment');
});

test('overview on a phone', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await open(page, PAGES.overview);
  await save(page, 'overview-mobile');
});

import type { Page } from '@playwright/test';

import { fillPayment, open, PAGES } from './support/pages';
import { expect, test } from './support/test';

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

/** The picture on the welcome page. It is a JPEG, because visitors load it. */
for (const colorScheme of ['light', 'dark'] as const) {
  test(`preview, ${colorScheme}`, async ({ page }) => {
    await page.emulateMedia({ colorScheme });
    await page.setViewportSize({ width: 1360, height: 840 });
    await open(page, PAGES.overview);
    const path = `src/features/session/images/dashboard-${colorScheme}.jpg`;
    await page.screenshot({ path, type: 'jpeg', quality: 82 });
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

for (const colorScheme of ['light', 'dark'] as const) {
  test(`welcome page, ${colorScheme}`, async ({ page, gateway }) => {
    gateway.sessions.current = null;
    await page.emulateMedia({ colorScheme });
    await showWelcomePage(page);
    await save(page, `welcome-${colorScheme}`);
  });
}

test('welcome page on a phone', async ({ page, gateway }) => {
  gateway.sessions.current = null;
  await page.setViewportSize({ width: 390, height: 844 });
  await showWelcomePage(page);
  await save(page, 'welcome-mobile');
});

test('session menu and reset', async ({ page }) => {
  await open(page, PAGES.overview);
  await page.getByRole('button', { name: /Sandbox/ }).click();
  await page.getByRole('menu').waitFor();
  await save(page, 'session-menu');
  await page.getByRole('menuitem', { name: 'Reset Demo' }).click();
  await page.getByRole('alertdialog').waitFor();
  await save(page, 'session-reset');
});

test('warning before the end of a session', async ({ page, gateway }) => {
  gateway.sessions.current!.expiresAt = Date.now() + 119_000;
  await page.goto(PAGES.overview);
  await page.getByRole('alertdialog').waitFor();
  // The dialog hides the page from everything that looks for roles.
  await page.locator('main table').first().waitFor();
  await expect(page.locator('main [aria-busy=true], main [role=status]')).toHaveCount(0);
  await save(page, 'session-warning');
});

async function showWelcomePage(page: Page) {
  await page.goto('/');
  const picture = page.getByRole('img', { name: /The PayEngine dashboard/ });
  await picture.evaluate((image: HTMLImageElement) => image.decode());
}

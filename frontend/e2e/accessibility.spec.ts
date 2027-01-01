import { AxeBuilder } from '@axe-core/playwright';
import type { Page } from '@playwright/test';

import { fillPayment, open, PAGES } from './support/pages';
import { expect, test } from './support/test';

async function check(page: Page, name: string) {
  const { violations } = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa', 'best-practice'])
    .analyze();
  const found = violations.map(({ id, nodes }) => `${id}: ${nodes.map(({ html }) => html).join(' | ')}`);
  expect(found, name).toEqual([]);
}

for (const colorScheme of ['light', 'dark'] as const) {
  test(`all pages are accessible in the ${colorScheme} theme`, async ({ page }) => {
    test.slow();
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' });
    for (const [name, path] of Object.entries(PAGES)) {
      await open(page, path);
      await check(page, name);
    }
  });

  test(`a short history is accessible in the ${colorScheme} theme`, async ({ page, gateway }) => {
    gateway.payments = gateway.payments.filter(({ createdAt }) => createdAt >= '2026-12-29T06:00:00.000Z');
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' });
    await open(page, '/');
    await expect(page.getByRole('button', { name: 'Hourly' })).toHaveAttribute('aria-pressed', 'true');
    await check(page, 'hourly');
    await page.getByRole('button', { name: 'Daily' }).click();
    await expect(page.getByRole('button', { name: 'Daily' })).toHaveAttribute('aria-pressed', 'true');
    await check(page, 'daily');
  });

  test(`dialogs and small screens are accessible in the ${colorScheme} theme`, async ({ page }) => {
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' });
    await open(page, '/');
    await page.getByRole('button', { name: 'New payment' }).click();
    await page.getByRole('button', { name: 'Review payment' }).click();
    await expect(page.getByText('Choose the account that pays.')).toBeVisible();
    await check(page, 'form with errors');
    await page.keyboard.press('Escape');
    await fillPayment(page, '6000');
    await check(page, 'review');
    await page.getByRole('button', { name: 'Pay $6,000.00' }).click();
    await expect(page.getByText('Payment held for review')).toBeVisible();
    await check(page, 'outcome');

    await open(page, PAGES.simulationRun);
    await page.getByRole('tab', { name: 'Execution Details' }).click();
    await page.getByRole('button', { name: 'Expand all' }).click();
    await page.getByRole('button', { name: /^Copy correlation ID/ }).hover();
    await expect(page.getByRole('tooltip')).toBeVisible();
    await check(page, 'execution details');
    await page.getByRole('button', { name: /^Run/ }).click();
    await expect(page.getByRole('alertdialog')).toBeVisible();
    await check(page, 'confirmation of a simulation');

    await page.setViewportSize({ width: 390, height: 844 });
    await open(page, '/payments');
    await check(page, 'cards');
    await page.getByRole('button', { name: 'Open navigation' }).click();
    await expect(page.getByRole('dialog')).toBeVisible();
    await check(page, 'menu');
  });
}

test('the navigation shows the focus of the keyboard within the header', async ({ page }) => {
  await open(page, '/payments');
  const link = page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Accounts' });
  const words = link.getByText('Accounts');
  const ring = () => words.evaluate((element) => getComputedStyle(element).boxShadow);
  const withoutFocus = await ring();

  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Overview' }).focus();
  await page.keyboard.press('Tab');
  await expect(link).toBeFocused();
  await expect.poll(ring).not.toBe(withoutFocus);
  const header = await page.getByRole('banner').boundingBox();
  const box = await words.boundingBox();
  expect(box!.y).toBeGreaterThan(header!.y + 2);
  expect(box!.y + box!.height).toBeLessThan(header!.y + header!.height - 2);

  await page.keyboard.press('Enter');
  await expect(page.getByRole('heading', { level: 1, name: 'Accounts' })).toBeVisible();
});

test('the navigation shows no focus after a click', async ({ page }) => {
  await open(page, '/');
  const link = page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Accounts' });
  const ring = () => link.getByText('Accounts').evaluate((element) => getComputedStyle(element).boxShadow);
  const withoutFocus = await ring();
  await link.click();
  await expect(page.getByRole('heading', { level: 1, name: 'Accounts' })).toBeVisible();
  expect(await ring()).toBe(withoutFocus);
});

test('a payment can be made with the keyboard alone', async ({ page, gateway }) => {
  await open(page, '/');
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to content' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();

  const button = page.getByRole('button', { name: 'New payment' });
  await button.focus();
  await page.keyboard.press('Enter');
  for (const [label, name] of [
    ['From account', 'Alex'],
    ['To account', 'Olivia'],
  ] as const) {
    await page.getByRole('combobox', { name: label }).focus();
    await page.keyboard.press('Enter');
    await page.keyboard.type(name);
    await expect(page.getByRole('option')).toHaveCount(1);
    await page.keyboard.press('Enter');
    await expect(page.getByRole('combobox', { name: label })).toBeFocused();
  }
  await page.keyboard.press('Tab');
  await expect(page.getByLabel('Amount')).toBeFocused();
  await page.keyboard.type('25');
  await page.keyboard.press('Enter');
  const confirm = page.getByRole('button', { name: 'Pay $25.00' });
  await confirm.focus();
  await expect(confirm).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByText('Payment completed')).toBeVisible();
  expect(gateway.received('POST', '/api/v1/payments')).toHaveLength(1);

  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(button).toBeFocused();
});

test('the focus stays on the page if the button of a dialog is gone', async ({ page }) => {
  await open(page, '/payments?status=COMPLETED');
  await page.getByRole('table', { name: 'Payments' }).getByRole('link').first().click();
  await page.getByRole('button', { name: 'Refund payment' }).click();
  await page.getByLabel('Reason').fill('Paid twice');
  await page.getByRole('button', { name: /^Refund \$/ }).click();
  await expect(page.getByText('Refund completed')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Refund payment' })).toHaveCount(0);
  await page.keyboard.press('Escape');
  await expect(page.getByRole('main')).toBeFocused();
});

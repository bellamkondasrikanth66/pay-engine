import type { Answer } from '../src/test/gateway/fakeGateway';
import { fillPayment, open } from './support/pages';
import { expect, test } from './support/test';

test('a payment moves the money and appears everywhere', async ({ page }) => {
  await open(page, '/');
  await fillPayment(page, '1250.50');
  const dialog = page.getByRole('dialog', { name: 'New payment' });
  await expect(dialog).toContainText('Alex Morgan');
  await expect(dialog).toContainText('Olivia Bennett');
  await page.getByRole('button', { name: 'Pay $1,250.50' }).click();
  await expect(page.getByText('Payment completed')).toBeVisible();
  await page.keyboard.press('Escape');

  await expect(page.getByRole('button', { name: 'Notifications, 4 unread' })).toBeVisible();
  const [, first] = await page.getByRole('table', { name: 'Recent payments' }).getByRole('row').all();
  await expect(first!).toContainText('$1,250.50');
  await page.getByRole('link', { name: 'Accounts', exact: true }).click();
  await expect(page.getByRole('row', { name: /Alex Morgan/ })).toContainText('$23,749.50');
});

test('a payment without an answer survives a reload and is made once', async ({ page, gateway }) => {
  gateway.on('POST', '/api/v1/payments', async (request): Promise<Answer> => {
    gateway.restore();
    await gateway.handle(request);
    return 'no-answer';
  });
  await open(page, '/');
  await fillPayment(page, '300');
  await page.getByRole('button', { name: 'Pay $300.00' }).click();
  await expect(page.getByText('We could not confirm this payment yet.')).toBeVisible();

  await page.reload();
  await page.getByRole('button', { name: 'Show payment' }).click();
  await page.getByRole('button', { name: 'Check payment' }).click();
  await expect(page.getByText('Payment completed')).toBeVisible();

  const keys = gateway.received('POST', '/api/v1/payments').map(({ headers }) => headers['idempotency-key']);
  expect(new Set(keys).size).toBe(1);
  expect(gateway.payments.filter(({ paymentReference }) => paymentReference.includes('NEW'))).toHaveLength(1);
});

test('a double click pays once', async ({ page, gateway }) => {
  await open(page, '/');
  await fillPayment(page, '10');
  await page.getByRole('button', { name: 'Pay $10.00' }).dblclick();
  await expect(page.getByText('Payment completed')).toBeVisible();
  expect(gateway.received('POST', '/api/v1/payments')).toHaveLength(1);
});

test('a payment can be refunded on a phone', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await open(page, '/payments?status=COMPLETED');
  await page.getByRole('list', { name: 'Payments' }).getByRole('link').first().click();
  await page.getByRole('button', { name: 'Refund payment' }).click();
  await page.getByLabel('Reason').fill('Paid twice');
  await page.getByRole('button', { name: /^Refund \$/ }).click();
  await expect(page.getByText('Refund completed')).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('heading', { name: 'Refunds' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Refund payment' })).toHaveCount(0);
});

test('the back button restores the list with its filters', async ({ page }) => {
  await open(page, '/payments');
  await page.getByRole('button', { name: 'Filters' }).click();
  await page.getByRole('button', { name: 'Refunded', exact: true }).click();
  await page.getByRole('button', { name: 'Apply filters' }).click();
  await expect(page).toHaveURL(/status=/);
  const filtered = page.url();
  await page.getByRole('table', { name: 'Payments' }).getByRole('link').first().click();
  await expect(page).toHaveURL(/\/payments\/0/);
  await page.goBack();
  await expect(page).toHaveURL(filtered);
  await expect(page.getByRole('button', { name: 'Filters (1)' })).toBeVisible();
});

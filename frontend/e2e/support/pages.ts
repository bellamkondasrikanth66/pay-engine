import type { Page } from '@playwright/test';

import { uuid } from '../../src/test/gateway/data';
import { expect } from './test';

export const PAGES = {
  overview: '/',
  accounts: '/accounts',
  account: `/accounts/${uuid(1, 1)}`,
  payments: '/payments',
  payment: `/payments/${uuid(3, 275)}`,
  ledger: `/ledger?account=${uuid(1, 1)}`,
  fraud: '/fraud',
  reconciliation: '/reconciliation',
  notifications: '/notifications',
  simulations: '/simulations',
  simulation: '/simulations/concurrent-payments',
  // The first run of the fixture, see test.ts
  simulationRun: `/simulations/payment-refund?run=${uuid(20, 1)}`,
  simulationDetails: `/simulations/payment-refund?run=${uuid(20, 1)}&tab=details`,
  simulationExplanation: `/simulations/payment-refund?run=${uuid(20, 1)}&tab=explanation`,
  recording: '/simulations/lost-response?view=recording',
};

/** Opens a page and waits until it shows its data. */
export async function open(page: Page, path: string) {
  await page.goto(path);
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await expect(page.getByRole('status', { name: 'Loading' })).toHaveCount(0);
  await expect(page.locator('main [aria-busy=true]')).toHaveCount(0);
}

export async function chooseAccount(page: Page, label: string, name: string) {
  await page.getByRole('combobox', { name: label }).click();
  await page.getByRole('option', { name }).click();
}

export async function fillPayment(page: Page, amount: string) {
  await page.getByRole('button', { name: 'New payment' }).click();
  await chooseAccount(page, 'From account', 'Alex Morgan');
  await chooseAccount(page, 'To account', 'Olivia Bennett');
  await page.getByLabel('Amount').fill(amount);
  await page.getByRole('button', { name: 'Review payment' }).click();
}

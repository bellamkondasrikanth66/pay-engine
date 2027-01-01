import { expect, type Page } from '@playwright/test';

/**
 * Starts a simulation like a visitor and returns the ID of the run. The gateway only accepts a few starts
 * in a row, so a refused start is tried again after a short wait.
 */
export async function start(page: Page, scenario: string) {
  await page.goto(`/simulations/${scenario}`);
  await page.getByRole('button', { name: /^Run Simulation/ }).click();
  await page.getByRole('button', { name: 'Run now' }).click();
  const tooSoon = page.getByRole('alertdialog').getByText(/too many/i);
  await expect(async () => {
    if (await tooSoon.isVisible()) {
      await page.getByRole('button', { name: 'Try again' }).click();
    }
    await expect(page).toHaveURL(/\?run=/, { timeout: 4000 });
  }).toPass({ timeout: 40_000 });
  return new URL(page.url()).searchParams.get('run')!;
}

export const seesResult = (page: Page) =>
  expect(page.getByRole('region', { name: 'Result' }).getByText('Passed', { exact: true })).toBeVisible({
    timeout: 60_000,
  });

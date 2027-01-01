import { expect, type Page } from '@playwright/test';

/** Starts a simulation like a visitor and returns the ID of the run. */
export async function start(page: Page, scenario: string) {
  await page.goto(`/simulations/${scenario}`);
  await page.getByRole('button', { name: /^Run Simulation/ }).click();
  await page.getByRole('button', { name: 'Run now' }).click();
  await expect(page).toHaveURL(/\?run=/);
  return new URL(page.url()).searchParams.get('run')!;
}

export const seesResult = (page: Page) =>
  expect(page.getByRole('region', { name: 'Result' }).getByText('Passed', { exact: true })).toBeVisible({
    timeout: 60_000,
  });

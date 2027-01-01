import { open } from './support/pages';
import { expect, test } from './support/test';

/** What a visitor has to find in each diagram. The evidence comes from runs of the real services. */
const SCENARIOS: Record<string, string[]> = {
  'duplicate-payment': ['Four duplicates recognized', 'One transfer posted'],
  'concurrent-payments': ['Two payments completed', 'Three payments rejected', '$50.00 remaining'],
  'insufficient-balance': ['Only $100.00 available', 'Unchanged, $0.00'],
  'high-value-payment': ['Review required', 'No transfer posted'],
  'fraudulent-payment': ['Payment refused', 'No transfer posted'],
  'lost-response': ['Response lost', 'Existing transfer found', 'Exactly one transfer'],
  'service-outage': ['One retry needed', 'One transfer posted'],
  'delayed-notification': ['Published after 5.3 s', 'Event confirmed'],
  'payment-refund': ['$200.00 posted', '$200.00 returned', '$500.00, restored'],
  'financial-integrity': ['9 of 9 checks passed', 'Comparison finished'],
};

for (const [scenario, results] of Object.entries(SCENARIOS)) {
  test(`the diagram of ${scenario} fits every screen in both themes`, async ({ page, gateway }) => {
    const { id } = gateway.simulations.add(scenario);
    await open(page, `/simulations/${scenario}?run=${id}`);
    const diagram = page.getByRole('img', { name: /^Diagram of the transaction flow/ });
    for (const [width, colorScheme] of [
      [1440, 'light'],
      [1024, 'dark'],
      [768, 'light'],
      [390, 'dark'],
      [320, 'light'],
    ] as const) {
      await page.emulateMedia({ colorScheme });
      await page.setViewportSize({ width, height: 900 });
      for (const result of results) {
        await expect(diagram.getByText(result).first()).toBeVisible();
      }
      await expect
        .poll(
          () =>
            diagram.evaluate((element) => {
              const area = element.getBoundingClientRect();
              const outside = [...element.querySelectorAll('[data-node] > *')].filter((part) => {
                const { left, right, top, bottom } = part.getBoundingClientRect();
                return (
                  left < area.left - 12 ||
                  right > area.right + 12 ||
                  top < area.top ||
                  bottom > area.bottom + 1
                );
              });
              return [
                ...outside.map((part) => part.textContent),
                ...(document.documentElement.scrollWidth > window.innerWidth ? ['the page'] : []),
              ];
            }),
          { message: `too wide at ${width} pixels` },
        )
        .toEqual([]);
    }
  });
}

test('the result and the diagram are in the first view of a laptop', async ({ page, gateway }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  for (const scenario of ['duplicate-payment', 'concurrent-payments', 'lost-response']) {
    const { id } = gateway.simulations.add(scenario);
    await open(page, `/simulations/${scenario}?run=${id}`);
    await expect(page.getByLabel('Key figures')).toBeInViewport({ ratio: 1 });
    await expect(page.getByRole('img', { name: /^Diagram/ })).toBeInViewport({ ratio: 1 });
  }
});

test('a live diagram follows the services and never claims more than they have confirmed', async ({
  page,
  gateway,
}) => {
  gateway.simulations.result = 'PENDING_RECOVERY';
  await open(page, '/simulations/lost-response');
  await expect(page.getByRole('region', { name: 'Expected flow' })).toBeVisible();
  await page.getByRole('button', { name: /^Run Simulation/ }).click();
  await page.getByRole('button', { name: 'Run now' }).click();
  const flow = page.getByRole('region', { name: 'Transaction flow' });
  await expect(flow.getByText('Live, as the services report it')).toBeVisible();
  await expect(flow.getByRole('img').getByText('Outcome unknown')).toBeVisible({ timeout: 10_000 });
  await expect(flow.getByText('Response lost').first()).toBeVisible();
  await expect(flow.getByText('Payment completed')).toHaveCount(0);
  await expect(flow.getByRole('group', { name: 'Visual replay' })).toHaveCount(0);

  gateway.simulations.result = 'PASSED';
  await expect(flow.getByText('Existing transfer found')).toBeVisible({ timeout: 10_000 });
  await expect(flow.getByRole('group', { name: 'Visual replay' })).toBeVisible();
});

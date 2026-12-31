import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import type { Payment } from '@/features/payments/api';
import { type Answer, type FakeResponse, FakeGateway, problem } from '@/test/gateway/fakeGateway';
import { renderApp } from '@/test/render';

const STORAGE_KEY = 'payengine.pending-payment';

type App = ReturnType<typeof renderApp>;

async function openForm(app: App) {
  await app.user.click(await screen.findByRole('button', { name: 'New payment' }));
  return screen.findByRole('dialog', { name: 'New payment' });
}

async function choose({ user }: App, label: string, name: RegExp) {
  await user.click(await screen.findByRole('combobox', { name: label }));
  await user.click(await screen.findByRole('option', { name }));
}

/** Everything up to the last button before money moves. */
async function review(app: App, amount = '200') {
  await openForm(app);
  await choose(app, 'From account', /Alex Morgan/);
  await choose(app, 'To account', /Olivia Bennett/);
  await app.user.type(screen.getByLabelText('Amount'), amount);
  await app.user.click(screen.getByRole('button', { name: 'Review payment' }));
  return screen.findByRole('button', { name: /^Pay \$/ });
}

const keys = (gateway: FakeGateway) =>
  gateway.received('POST', '/api/v1/payments').map(({ headers }) => headers['idempotency-key']);

const stored = () => sessionStorage.getItem(STORAGE_KEY);

describe('the payment form', () => {
  it('shows balances and does not offer accounts that cannot pay', async () => {
    const app = renderApp('/payments');
    await openForm(app);
    await app.user.click(await screen.findByRole('combobox', { name: 'From account' }));

    expect(await screen.findByRole('option', { name: /Alex Morgan.*\$25,000\.00/ })).toBeEnabled();
    expect(await screen.findByRole('option', { name: /Liam Turner.*Frozen/ })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
    expect(await screen.findByRole('option', { name: /Grace Kim.*No wallet/ })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
  });

  it('finds an account by its number', async () => {
    const app = renderApp('/payments');
    await openForm(app);
    await app.user.click(await screen.findByRole('combobox', { name: 'From account' }));
    await app.user.type(await screen.findByPlaceholderText('Search by name or number'), 'PE048213977107');
    await waitFor(() => expect(screen.getAllByRole('option')).toHaveLength(1));
    expect(screen.getByRole('option')).toHaveTextContent('Olivia Bennett');
  });

  it('is reviewed with Enter, and not cancelled', async () => {
    const app = renderApp('/payments');
    await openForm(app);
    await choose(app, 'From account', /Alex Morgan/);
    await choose(app, 'To account', /Olivia Bennett/);
    await app.user.type(screen.getByLabelText('Amount'), '25{Enter}');
    expect(await screen.findByRole('button', { name: 'Pay $25.00' })).toBeVisible();
    expect(screen.getByRole('dialog', { name: 'New payment' })).toHaveAttribute('data-state', 'open');
  });

  it('explains all mistakes and sends nothing', async () => {
    const app = renderApp('/payments');
    await openForm(app);
    await app.user.click(await screen.findByRole('button', { name: 'Review payment' }));
    expect(await screen.findByText('Choose the account that pays.')).toBeVisible();
    expect(screen.getByLabelText('Amount')).toHaveAccessibleDescription('Enter an amount.');
    expect(app.gateway.received('POST', '/api/v1/payments')).toHaveLength(0);
  });

  it('does not offer more than the account holds', async () => {
    const app = renderApp('/payments');
    await openForm(app);
    await choose(app, 'From account', /Sophia Carter/);
    await choose(app, 'To account', /Olivia Bennett/);
    await screen.findByText('$8,000.00');
    await app.user.type(screen.getByLabelText('Amount'), '8000.01');
    await app.user.click(screen.getByRole('button', { name: 'Review payment' }));
    expect(await screen.findByText('This is more than the available $8,000.00.')).toBeVisible();
  });

  it('still works if the balance is not available', async () => {
    const gateway = new FakeGateway().on('GET', '/api/v1/ledger/balances', () =>
      problem(503, 'SERVICE_UNAVAILABLE', 'The ledger is not available.'),
    );
    const app = renderApp('/payments', gateway);
    await openForm(app);
    await choose(app, 'From account', /Alex Morgan/);
    expect(await screen.findByText('The balance is not available right now')).toBeVisible();
  });
});

describe('submitting a payment', () => {
  it('pays only after the user has confirmed the exact amount', async () => {
    const app = renderApp('/payments');
    const pay = await review(app, '1,250.5');
    expect(pay).toHaveTextContent('Pay $1,250.50');
    expect(app.gateway.received('POST', '/api/v1/payments')).toHaveLength(0);

    await app.user.click(pay);
    expect(await screen.findByText('Payment completed')).toBeVisible();
    const [request] = app.gateway.received('POST', '/api/v1/payments');
    expect(request?.body).toMatchObject({ amount: '1250.50', currency: 'USD' });
    expect(request?.headers['idempotency-key']).toMatch(/^[0-9a-f-]{36}$/);
    expect(stored()).toBeNull();
  });

  it('stores the key before the request leaves, and sends only one for two clicks', async () => {
    let answer: (response: FakeResponse) => void = () => undefined;
    const waiting = new Promise<FakeResponse>((resolve) => {
      answer = resolve;
    });
    const seen: (string | null)[] = [];
    const gateway = new FakeGateway().on('POST', '/api/v1/payments', () => {
      seen.push(stored());
      return waiting;
    });
    const app = renderApp('/payments', gateway);
    const pay = await review(app);
    pay.click();
    pay.click();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Sending payment' })).toBeDisabled());

    expect(gateway.received('POST', '/api/v1/payments')).toHaveLength(1);
    expect(JSON.parse(seen[0] ?? '{}')).toMatchObject({
      key: keys(gateway)[0],
      request: { amount: '200.00' },
    });
    // The answer must not arrive while nobody looks.
    await app.user.keyboard('{Escape}');
    expect(screen.getByRole('dialog', { name: 'New payment' })).toBeVisible();
    answer(problem(429, 'RATE_LIMITED', 'Too many requests.'));
    expect(await screen.findByText('The payment was not sent')).toBeVisible();
  });

  it('keeps the key while the outcome is unknown, and pays once', async () => {
    const gateway = new FakeGateway();
    // The payment is made, and the answer gets lost.
    gateway.on('POST', '/api/v1/payments', async (request): Promise<Answer> => {
      gateway.restore();
      await gateway.handle(request);
      return 'no-answer';
    });
    const app = renderApp('/payments', gateway);
    await app.user.click(await review(app));

    expect(await screen.findByText('We could not confirm this payment yet.')).toBeVisible();
    expect(screen.queryByText(/failed|declined/i, { selector: '[role=alert] *' })).toBeNull();
    expect(stored()).not.toBeNull();

    await app.user.click(screen.getByRole('button', { name: 'Check payment' }));
    expect(await screen.findByText('Payment completed')).toBeVisible();
    expect(new Set(keys(gateway)).size).toBe(1);
    expect(gateway.payments.filter(({ paymentReference }) => paymentReference.includes('NEW'))).toHaveLength(
      1,
    );
    expect(stored()).toBeNull();
  });

  it('recovers a payment after a reload', async () => {
    const gateway = new FakeGateway().on('POST', '/api/v1/payments', () => 'no-answer');
    const first = renderApp('/payments', gateway);
    await first.user.click(await review(first));
    await screen.findByRole('button', { name: 'Check payment' });
    const [key] = keys(gateway);
    first.unmount();

    gateway.restore();
    const second = renderApp('/', gateway);
    await second.user.click(await screen.findByRole('button', { name: 'Show payment' }));
    expect(await screen.findByText('This payment has not been confirmed yet.')).toBeVisible();
    await second.user.click(screen.getByRole('button', { name: 'Check payment' }));
    expect(await screen.findByText('Payment completed')).toBeVisible();
    expect(new Set(keys(gateway))).toEqual(new Set([key]));
  });

  it('does not say "not sent" after an attempt that may have worked', async () => {
    const gateway = new FakeGateway().on('POST', '/api/v1/payments', () => 'no-answer');
    const app = renderApp('/payments', gateway);
    await app.user.click(await review(app));
    await screen.findByRole('button', { name: 'Check payment' });
    gateway.on('POST', '/api/v1/payments', () => problem(429, 'RATE_LIMITED', 'Too many requests.'));
    await app.user.click(screen.getByRole('button', { name: 'Check payment' }));
    await waitFor(() => expect(keys(gateway)).toHaveLength(2));
    expect(await screen.findByRole('button', { name: 'Check payment' })).toBeEnabled();
    expect(screen.queryByText('The payment was not sent')).toBeNull();
  });

  it('asks before it forgets a payment with an unknown outcome', async () => {
    const gateway = new FakeGateway().on('POST', '/api/v1/payments', () => 'no-answer');
    const app = renderApp('/payments', gateway);
    await app.user.click(await review(app));
    await app.user.click(await screen.findByRole('button', { name: 'Stop checking' }));
    const question = await screen.findByRole('alertdialog', { name: 'Stop checking this payment?' });
    expect(stored()).not.toBeNull();
    await app.user.click(within(question).getByRole('button', { name: 'Stop checking' }));
    expect(stored()).toBeNull();
  });

  it('waits as long as the gateway asks for, and then uses the same key', async () => {
    const gateway = new FakeGateway().on('POST', '/api/v1/payments', () => ({
      ...problem(429, 'RATE_LIMITED', 'Too many requests. Try again later.'),
      headers: { 'Retry-After': '1' },
    }));
    const app = renderApp('/payments', gateway);
    await app.user.click(await review(app));
    expect(await screen.findByText('Too many requests. Try again later.')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Try again in 1 s' })).toBeDisabled();
    gateway.restore();
    await app.user.click(await screen.findByRole('button', { name: 'Try again' }, { timeout: 3000 }));
    expect(await screen.findByText('Payment completed')).toBeVisible();
    expect(new Set(keys(gateway)).size).toBe(1);
  });

  it('uses a new key after the payment was changed', async () => {
    const gateway = new FakeGateway().on('POST', '/api/v1/payments', () =>
      problem(503, 'SERVICE_UNAVAILABLE', 'The payment service is not available.', {
        outcome: 'NOT_PERFORMED',
      }),
    );
    const app = renderApp('/payments', gateway);
    await app.user.click(await review(app));
    await app.user.click(await screen.findByRole('button', { name: 'Edit' }));
    gateway.restore();
    expect(await screen.findByLabelText('Amount')).toHaveValue('200.00');
    await app.user.click(screen.getByRole('button', { name: 'Review payment' }));
    await app.user.click(await screen.findByRole('button', { name: /^Pay/ }));
    await screen.findByText('Payment completed');
    expect(new Set(keys(gateway)).size).toBe(2);
  });

  it('explains a rejection without internal reasons', async () => {
    const app = renderApp('/payments');
    await app.user.click(await review(app, '12000'));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Payment declined');
    expect(alert).toHaveTextContent('No money was moved.');
    expect(alert).not.toHaveTextContent(/fraud|risk|rule|score/i);
    expect(screen.queryByRole('button', { name: 'Check payment' })).toBeNull();
  });

  it('shows what the payment service did not accept in the form', async () => {
    const gateway = new FakeGateway().on('POST', '/api/v1/payments', () =>
      problem(400, 'VALIDATION_FAILED', 'The request is not valid.', {
        errors: [{ field: 'amount', message: 'is too large' }],
      }),
    );
    const app = renderApp('/payments', gateway);
    await app.user.click(await review(app));
    expect(await screen.findByText('amount: is too large')).toBeVisible();
    expect(screen.getByLabelText('Amount')).toHaveValue('200.00');
  });
});

describe('following a payment', () => {
  const answerWith = (status: string) => {
    const gateway = new FakeGateway();
    gateway.on('POST', '/api/v1/payments', async (request) => {
      gateway.restore();
      const response = (await gateway.handle(request)) as FakeResponse;
      const payment = { ...(response.body as Payment), status, completedAt: null };
      gateway.payments[0] = payment;
      return { status: 202, body: payment };
    });
    return gateway;
  };
  const polls = (gateway: FakeGateway) =>
    gateway
      .received('GET', '/api/v1/payments/:id')
      .filter(({ path }) => !path.endsWith('summary') && !path.endsWith('timeline'));

  it('shows the end of a payment that takes longer', async () => {
    const gateway = answerWith('PROCESSING');
    const app = renderApp('/payments', gateway);
    await app.user.click(await review(app));
    expect(await screen.findByText('Payment is being processed')).toBeVisible();
    gateway.payments[0] = { ...gateway.payments[0]!, status: 'COMPLETED' };
    expect(await screen.findByText('Payment completed', {}, { timeout: 4000 })).toBeVisible();
  });

  it('does not keep asking about a payment that waits for a person', async () => {
    const interval = vi.spyOn(window, 'setInterval');
    const gateway = answerWith('FRAUD_REVIEW');
    const app = renderApp('/payments', gateway);
    await app.user.click(await review(app, '6000'));
    expect(await screen.findByText('Payment held for review')).toBeVisible();
    expect(screen.getByText('The payment is held for review. No money was moved.')).toBeVisible();
    const before = polls(gateway).length;
    await new Promise((resolve) => setTimeout(resolve, 1300));
    expect(polls(gateway)).toHaveLength(before);
    interval.mockRestore();
  });
});

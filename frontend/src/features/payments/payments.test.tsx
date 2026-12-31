import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { type Answer, FakeGateway, problem } from '@/test/gateway/fakeGateway';
import { setMediaQueries } from '@/test/media';
import { renderApp } from '@/test/render';

const rows = () =>
  within(screen.getByRole('table', { name: 'Payments' }))
    .getAllByRole('row')
    .slice(1);

const lastSearch = (gateway: FakeGateway) => gateway.received('GET', '/api/v1/payments').at(-1)!.query;

describe('the list of payments', () => {
  it('shows one page, with names instead of IDs', async () => {
    const { gateway } = renderApp('/payments');
    await screen.findByRole('table', { name: 'Payments' });
    expect(rows()).toHaveLength(20);
    expect(await screen.findAllByText('Olivia Bennett')).not.toHaveLength(0);
    // One request for all names, and not one for each row.
    expect(gateway.received('GET', '/api/v1/accounts/:id')).toHaveLength(0);
  });

  it('keeps a link and its focus when the names arrive', async () => {
    let answer: () => void = () => undefined;
    const waiting = new Promise<void>((resolve) => {
      answer = resolve;
    });
    const gateway = new FakeGateway();
    gateway.on('GET', '/api/v1/accounts', async (request): Promise<Answer> => {
      await waiting;
      gateway.restore();
      return gateway.handle(request);
    });
    renderApp('/payments', gateway);
    await screen.findByRole('table', { name: 'Payments' });
    const link = within(rows()[0]!).getByRole('link');
    link.focus();
    answer();
    await screen.findAllByText('Olivia Bennett');
    expect(link).toHaveFocus();
  });

  it('turns pages and keeps the page in the address', async () => {
    const { user, router, gateway } = renderApp('/payments');
    await user.click(await screen.findByRole('button', { name: 'Next page' }));
    await screen.findByText(/^21–40 of/);
    expect(router.state.location.search).toBe('?page=2');
    expect(lastSearch(gateway).get('page')).toBe('1');
  });

  it('searches for a name in the account service first', async () => {
    const { user, router, gateway } = renderApp('/payments?page=3');
    await user.type(await screen.findByRole('searchbox'), 'olivia');
    await waitFor(() => expect(router.state.location.search).toBe('?q=olivia'));
    await waitFor(() => expect(lastSearch(gateway).getAll('accountId')).toHaveLength(1));
    expect(
      gateway.received('GET', '/api/v1/accounts').filter(({ query }) => query.has('search')),
    ).toHaveLength(1);
  });

  it('finds a payment by its reference', async () => {
    const gateway = new FakeGateway();
    const { paymentReference } = gateway.payments[5]!;
    renderApp(`/payments?q=${paymentReference.toLowerCase()}`, gateway);
    await screen.findByText(/^1–1 of 1/);
    expect(rows()[0]).toHaveTextContent(paymentReference);
  });

  it('explains why a search cannot match', async () => {
    renderApp('/payments?q=PAY-123');
    expect(await screen.findByText(/Enter the complete reference/)).toBeVisible();
  });

  it('filters by status, date and amount on the server', async () => {
    const { user, gateway, router } = renderApp('/payments');
    await user.click(await screen.findByRole('button', { name: 'Filters' }));
    const form = await screen.findByRole('form', { name: 'Filters' });
    await user.click(within(form).getByRole('button', { name: 'Declined' }));
    await user.type(within(form).getByLabelText('First day'), '2026-12-01');
    await user.type(within(form).getByLabelText('Smallest amount'), '12,000');
    await user.click(within(form).getByRole('button', { name: 'Apply filters' }));

    await waitFor(() => expect(lastSearch(gateway).get('minAmount')).toBe('12000.00'));
    expect(lastSearch(gateway).getAll('status')).toEqual(['REJECTED']);
    expect(lastSearch(gateway).get('from')).toBe('2026-12-01T06:00:00.000Z');
    expect(screen.getByRole('button', { name: 'Filters (3)' })).toBeVisible();

    await user.click(screen.getAllByRole('button', { name: 'Clear filters' })[0]!);
    expect(router.state.location.search).toBe('');
  });

  it('refuses limits that contradict each other', async () => {
    const { user } = renderApp('/payments?min=10.00&max=20.00');
    await user.click(await screen.findByRole('button', { name: 'Filters (1)' }));
    await user.clear(await screen.findByLabelText('Largest amount'));
    await user.type(screen.getByLabelText('Largest amount'), '5');
    await user.click(screen.getByRole('button', { name: 'Apply filters' }));
    expect(screen.getByRole('alert')).toHaveTextContent(
      'The smallest amount must not be above the largest one.',
    );
  });

  it('returns from the details to the same filters', async () => {
    const { user, router } = renderApp('/payments?status=REFUNDED');
    await screen.findByRole('table', { name: 'Payments' });
    await user.click(within(rows()[0]!).getByRole('link'));
    await waitFor(() => expect(router.state.location.pathname).not.toBe('/payments'));
    await user.click(await screen.findByRole('link', { name: 'Payments', current: false }));
    expect(`${router.state.location.pathname}${router.state.location.search}`).toBe(
      '/payments?status=REFUNDED',
    );
  });

  it('becomes a list of cards on a phone', async () => {
    setMediaQueries({ 'width < 48rem': true });
    renderApp('/payments');
    expect(await screen.findByRole('list', { name: 'Payments' })).toBeVisible();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('tells an empty list from a service that is not available', async () => {
    const empty = new FakeGateway();
    empty.payments = [];
    const { unmount } = renderApp('/payments', empty);
    expect(await screen.findByText('No payments yet')).toBeVisible();
    unmount();

    const broken = new FakeGateway().on('GET', '/api/v1/payments', () =>
      problem(503, 'SERVICE_UNAVAILABLE', 'The payment service is not available.'),
    );
    const { user } = renderApp('/payments', broken);
    expect(await screen.findByRole('alert')).toHaveTextContent('The payment service is not available.');
    broken.restore();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('table', { name: 'Payments' })).toBeVisible();
  });
});

describe('the details of a payment', () => {
  const open = (status: string, gateway = new FakeGateway()) => {
    const payment = gateway.payments.find((candidate) => candidate.status === status)!;
    return { payment, ...renderApp(`/payments/${payment.id}`, gateway) };
  };

  it('shows the recorded history in its order', async () => {
    open('REFUNDED');
    const card = (await screen.findByRole('heading', { name: 'History' })).closest('section')!;
    const items = await within(card).findAllByRole('listitem');
    expect(items.map((item) => item.querySelector('p')?.textContent)).toEqual([
      'Initiated',
      'Validating',
      'Processing',
      'Completed',
      'Refund pending',
      'Refunded',
    ]);
    expect(await screen.findByRole('heading', { name: 'Refunds' })).toBeVisible();
  });

  it.each(['FRAUD_REVIEW', 'REJECTED', 'REFUNDED', 'MANUAL_REVIEW'])(
    'offers no refund for %s',
    async (status) => {
      open(status);
      await screen.findByRole('heading', { name: 'History' });
      expect(screen.queryByRole('button', { name: 'Refund payment' })).toBeNull();
    },
  );

  it('does not find a payment that does not exist', async () => {
    renderApp('/payments/00000003-0000-4000-8000-000000099999');
    expect(await screen.findByText('Payment not found')).toBeVisible();
  });

  it('refunds the full amount once', async () => {
    const { user, gateway, payment } = open('COMPLETED');
    await user.click(await screen.findByRole('button', { name: 'Refund payment' }));
    const dialog = await screen.findByRole('dialog', { name: 'Refund payment' });
    const confirm = within(dialog).getByRole('button', { name: /^Refund \$/ });
    await user.click(confirm);
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Enter a reason.');

    await user.type(within(dialog).getByLabelText('Reason'), 'Wrong recipient');
    confirm.click();
    confirm.click();
    expect(await within(dialog).findByText('Refund completed')).toBeVisible();
    const requests = gateway.received('POST', '/api/v1/payments/:id/refund');
    expect(requests).toHaveLength(1);
    expect(requests[0]?.body).toEqual({ reason: 'Wrong recipient' });
    expect(gateway.refunds.filter(({ paymentId }) => paymentId === payment.id)).toHaveLength(1);

    await user.keyboard('{Escape}');
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Refund payment' })).toBeNull());
  });

  it('finds out what became of a refund without an answer', async () => {
    const gateway = new FakeGateway();
    gateway.on('POST', '/api/v1/payments/:id/refund', async (request): Promise<Answer> => {
      gateway.restore();
      await gateway.handle(request);
      return 'no-answer';
    });
    const { user, payment } = open('COMPLETED', gateway);
    await user.click(await screen.findByRole('button', { name: 'Refund payment' }));
    await user.type(await screen.findByLabelText('Reason'), 'Twice');
    await user.click(screen.getByRole('button', { name: /^Refund \$/ }));
    expect(await screen.findByText('We could not confirm this refund yet.')).toBeVisible();
    expect(sessionStorage.getItem(`payengine.pending-refund.${payment.id}`)).not.toBeNull();

    await user.click(screen.getByRole('button', { name: 'Check refund' }));
    expect(await screen.findByText('Refund completed')).toBeVisible();
    const keys = gateway
      .received('POST', '/api/v1/payments/:id/refund')
      .map(({ headers }) => headers['idempotency-key']);
    expect(new Set(keys).size).toBe(1);
    expect(gateway.refunds.filter(({ paymentId }) => paymentId === payment.id)).toHaveLength(1);
  });

  it('explains that the recipient has spent the money', async () => {
    const gateway = new FakeGateway();
    const { payment, user } = open('COMPLETED', gateway);
    gateway.accounts.find(({ id }) => id === payment.destinationAccountId)!.cents = 0n;
    await user.click(await screen.findByRole('button', { name: 'Refund payment' }));
    await user.type(await screen.findByLabelText('Reason'), 'Returned');
    await user.click(screen.getByRole('button', { name: /^Refund \$/ }));
    expect(await screen.findByText('The refund was not made')).toBeVisible();
    expect(screen.getAllByText(/does not have enough money/)).not.toHaveLength(0);
  });
});

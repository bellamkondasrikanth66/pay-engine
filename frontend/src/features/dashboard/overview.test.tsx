import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { FakeGateway, problem } from '@/test/gateway/fakeGateway';
import { renderApp } from '@/test/render';

const figures = () => screen.getByRole('region', { name: 'Key figures' });
const metric = async (name: RegExp) => {
  await screen.findByRole('region', { name: 'Key figures' });
  return within(figures()).findByRole('button', { name });
};
const recent = () => screen.getByRole('table', { name: 'Recent payments' });
const lastSearch = (gateway: FakeGateway) => gateway.received('GET', '/api/v1/payments').at(-1)!.query;

describe('the overview', () => {
  it('shows what the services report, with the change since the period before', async () => {
    const { gateway } = renderApp('/');
    const sum = (...statuses: string[]) =>
      gateway.payments
        .filter(
          ({ status, createdAt }) => statuses.includes(status) && createdAt >= '2026-12-01T06:00:00.000Z',
        )
        .reduce((cents, { amount }) => cents + Number(amount.replace('.', '')), 0);
    const net = (sum('COMPLETED', 'REFUNDED') - sum('REFUNDED')) / 100;
    const expected = net.toLocaleString('en-US', { minimumFractionDigits: 2 });
    expect(await metric(/^Net volume/)).toHaveTextContent(`$${expected}`);
    expect(await metric(/^Net volume.*% vs prior period$/)).toBeVisible();
    // The current day is not over, so the period before ends at the same time of its last day.
    const [current, previous] = gateway.received('GET', '/api/v1/payments/summary').map(({ query }) => query);
    expect(current?.get('from')).toBe('2026-12-01T06:00:00.000Z');
    expect(previous?.get('from')).toBe('2026-11-01T05:00:00.000Z');
    expect(previous?.get('to')).toBe('2026-11-30T21:30:00.000Z');
  });

  it('offers the numbers of the chart as a table, for the chosen figure', async () => {
    const { user } = renderApp('/');
    await user.click(await metric(/^Refunded/));
    expect(await screen.findByRole('heading', { name: 'Refunded over time' })).toBeVisible();
    expect(await metric(/^Refunded/)).toHaveAttribute('aria-pressed', 'true');
    const table = screen.getByRole('table', { name: /Refunded over time/ });
    expect(within(table).getAllByRole('row')).toHaveLength(31);
  });

  it('changes everything with the date range, and keeps it in the address', async () => {
    const { user, router, gateway } = renderApp('/');
    await user.click(await screen.findByRole('button', { name: 'Date range: Last 30 days' }));
    await user.click(await screen.findByRole('button', { name: 'Last 7 days' }));
    expect(router.state.location.search).toBe('?range=7d');
    const from = '2026-12-24T06:00:00.000Z';
    await waitFor(() => expect(lastSearch(gateway).get('from')).toBe(from));
    expect(
      gateway.received('GET', '/api/v1/payments/summary').some(({ query }) => query.get('from') === from),
    ).toBe(true);
  });

  it('refuses a custom range that cannot be', async () => {
    const { user, router } = renderApp('/');
    await user.click(await screen.findByRole('button', { name: /^Date range/ }));
    await user.clear(await screen.findByLabelText('To'));
    await user.type(screen.getByLabelText('To'), '2026-11-01');
    await user.click(screen.getByRole('button', { name: 'Apply custom range' }));
    expect(screen.getByRole('alert')).toBeVisible();
    expect(router.state.location.search).toBe('');
  });

  it('leads from a status to its payments', async () => {
    const { user, router } = renderApp('/');
    await user.click(await screen.findByRole('link', { name: /^In review/ }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/payments'));
    const params = new URLSearchParams(router.state.location.search);
    expect(params.get('status')).toContain('FRAUD_REVIEW');
    expect(params.get('from')).toBe('2026-12-01');
  });

  it('searches, filters and turns the pages of the recent payments', async () => {
    const { user, gateway } = renderApp('/');
    await screen.findByRole('table', { name: 'Recent payments' });
    expect(within(recent()).getAllByRole('row')).toHaveLength(11);
    await user.click(screen.getByRole('button', { name: 'Next page' }));
    await screen.findByText(/^11–20 of/);

    await user.click(screen.getByRole('combobox', { name: 'Payment status' }));
    await user.click(await screen.findByRole('option', { name: 'Refunded' }));
    await waitFor(() => expect(lastSearch(gateway).getAll('status')).toContain('REFUNDED'));
    expect(lastSearch(gateway).get('page')).toBe('0');

    await user.type(screen.getByRole('searchbox'), 'nobody');
    expect(await screen.findByText('No payments found')).toBeVisible();
  });

  it('is honest about a period without payments', async () => {
    const gateway = new FakeGateway();
    gateway.payments = [];
    renderApp('/', gateway);
    expect(await metric(/^Net volume.*\$0\.00/)).toHaveTextContent('From 0 completed payments');
    expect(figures()).not.toHaveTextContent('prior period');
    expect(await screen.findAllByText('No payments in this period')).toHaveLength(2);
  });

  it('shows a short history by the hour, and by the day if the user prefers that', async () => {
    const gateway = new FakeGateway();
    gateway.payments = gateway.payments.filter(({ createdAt }) => createdAt >= '2026-12-29T06:00:00.000Z');
    const { user } = renderApp('/', gateway);
    const chart = await screen.findByRole('table', { name: 'Net volume over time' });
    expect(within(chart).getAllByRole('row')).toHaveLength(49);
    expect(within(chart).getByRole('rowheader', { name: 'Dec 29, 2 PM' })).toBeInTheDocument();
    expect(screen.getByText('Dec 29 – Dec 30, by hour')).toBeVisible();
    expect(screen.queryByText('Previous period')).toBeNull();
    const [request] = gateway
      .received('GET', '/api/v1/payments/timeline')
      .filter(({ query }) => query.get('interval') === 'HOUR');
    expect(request?.query.get('from')).toBe('2026-12-29T06:00:00.000Z');
    expect(request?.query.get('to')).toBe('2026-12-31T06:00:00.000Z');

    await user.click(screen.getByRole('button', { name: 'Daily' }));
    const daily = await screen.findByRole('table', { name: 'Net volume over time' });
    expect(within(daily).getAllByRole('row')).toHaveLength(31);
  });

  it('offers no hours for a long history', async () => {
    renderApp('/');
    expect(await screen.findByText('Previous period')).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Hourly' })).toBeNull();
  });

  it('keeps working in parts if one request fails', async () => {
    const gateway = new FakeGateway().on('GET', '/api/v1/payments/timeline', () =>
      problem(503, 'SERVICE_UNAVAILABLE', 'The payment service is not available.'),
    );
    const { user } = renderApp('/', gateway);
    expect(await screen.findByText('The chart could not be loaded')).toBeVisible();
    expect(await metric(/^Net volume/)).toBeVisible();
    gateway.restore();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(screen.queryByText('The chart could not be loaded')).toBeNull());
  });

  it('shows no invented numbers if nothing answers', async () => {
    const gateway = new FakeGateway().on('GET', '/api/v1/payments.*', () => 'no-answer');
    renderApp('/', gateway);
    expect(await screen.findByText('The key figures could not be loaded')).toBeVisible();
    expect(document.querySelector('main')).not.toHaveTextContent('$');
  });
});

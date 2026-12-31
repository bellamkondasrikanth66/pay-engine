import { screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { FakeGateway } from '@/test/gateway/fakeGateway';
import { renderApp } from '@/test/render';

describe('the fraud monitor', () => {
  it('shows held and blocked payments apart, and calls neither prevented fraud', async () => {
    const { gateway } = renderApp('/fraud');
    const held = gateway.payments.filter(
      ({ status, createdAt }) => status === 'FRAUD_REVIEW' && createdAt >= '2026-12-01T06:00:00.000Z',
    );
    const decisions = (await screen.findByRole('heading', { name: 'Decisions' })).closest('section')!;
    expect(within(decisions).getByText('Held for review').closest('li')).toHaveTextContent(
      `Held for review${held.length}`,
    );
    expect(within(decisions).getByText('Blocked')).toBeVisible();
    const main = document.querySelector('main')!;
    expect(main).toHaveTextContent('It was not proven to be fraud');
    expect(main).not.toHaveTextContent(/saved|fraud prevented/i);
  });

  it('offers no decision about a payment', async () => {
    renderApp('/fraud');
    await screen.findByRole('heading', { name: 'Decisions' });
    expect(screen.queryByRole('button', { name: /approve|release|reject|resolve/i })).toBeNull();
  });

  it('is honest about a period without assessments', async () => {
    const gateway = new FakeGateway();
    gateway.payments = [];
    renderApp('/fraud', gateway);
    expect(await screen.findByText('Nothing was assessed')).toBeVisible();
    expect(screen.getByText('No rule was triggered')).toBeVisible();
    await waitFor(() =>
      expect(screen.getByText('Average risk score').parentElement).toHaveTextContent('None'),
    );
  });
});

import type { QueryClient } from '@tanstack/react-query';
import { render } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { vi } from 'vitest';

import { createQueryClient } from '@/api/queryClient';
import { AppProviders } from '@/app/providers/AppProviders';
import { routes } from '@/app/router/routes';

import { FakeGateway, toJson } from './gateway/fakeGateway';

/** Sends everything that the application requests to a fake gateway. */
export function stubGateway(gateway = new FakeGateway()): FakeGateway {
  vi.stubGlobal('fetch', async (input: string, init: RequestInit) => {
    const url = new URL(input, 'http://localhost:5173');
    const answer = await gateway.handle({
      method: init.method ?? 'GET',
      path: url.pathname,
      query: url.searchParams,
      headers: Object.fromEntries(new Headers(init.headers)),
      body: typeof init.body === 'string' ? (JSON.parse(init.body) as Record<string, string>) : {},
    });
    if (init.signal?.aborted) {
      throw init.signal.reason;
    }
    if (answer === 'no-answer') {
      throw new TypeError('Failed to fetch');
    }
    const body = answer.status === 204 ? null : toJson(answer.body ?? null);
    return new Response(body, { status: answer.status, headers: answer.headers });
  });
  return gateway;
}

/** The whole application at one address, as a user would see it. */
export function renderApp(path: string, gateway = new FakeGateway()) {
  stubGateway(gateway);
  const queryClient: QueryClient = createQueryClient();
  // The waiting time between two attempts is tested on its own.
  queryClient.setDefaultOptions({ queries: { ...queryClient.getDefaultOptions().queries, retry: false } });
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  const view = render(
    <AppProviders queryClient={queryClient}>
      <RouterProvider router={router} />
    </AppProviders>,
  );
  return { ...view, gateway, router, queryClient, user: userEvent.setup() };
}

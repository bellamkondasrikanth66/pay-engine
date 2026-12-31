import { Suspense } from 'react';
import { Outlet, ScrollRestoration } from 'react-router';

import { LoadingPage } from '@/components/shared/LoadingSkeleton';
import { NewPaymentProvider } from '@/features/payments/create/NewPaymentProvider';

import { AppHeader } from './AppHeader';

export function AppLayout() {
  return (
    <NewPaymentProvider>
      <a
        href="#content"
        className="sr-only z-50 rounded-lg bg-primary px-4 py-2 font-medium text-primary-foreground focus:not-sr-only focus:fixed focus:top-3 focus:left-3"
      >
        Skip to content
      </a>
      <AppHeader />
      <main id="content" tabIndex={-1} className="page-width pt-6 pb-16 outline-none compact:pt-8">
        <Suspense fallback={<LoadingPage />}>
          <Outlet />
        </Suspense>
      </main>
      <ScrollRestoration getKey={(location) => location.pathname} />
    </NewPaymentProvider>
  );
}

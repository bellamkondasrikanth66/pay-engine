import type { RouteObject } from 'react-router';

import { LoadingPage } from '@/components/shared/LoadingSkeleton';

import { AppLayout } from '../layouts/AppLayout';
import { ErrorPage } from '../pages/ErrorPage';
import { NotFoundPage } from '../pages/NotFoundPage';

/** Every page is loaded when it is first opened. */
export const routes: RouteObject[] = [
  {
    path: '/',
    Component: AppLayout,
    HydrateFallback: LoadingPage,
    ErrorBoundary: ErrorPage,
    children: [
      {
        // A defect of one page leaves the navigation usable.
        ErrorBoundary: ErrorPage,
        children: [
          {
            index: true,
            lazy: async () => ({
              Component: (await import('@/features/dashboard/OverviewPage')).OverviewPage,
            }),
          },
          {
            path: 'accounts',
            lazy: async () => ({
              Component: (await import('@/features/accounts/AccountsPage')).AccountsPage,
            }),
          },
          {
            path: 'accounts/:id',
            lazy: async () => ({
              Component: (await import('@/features/accounts/AccountDetailsPage')).AccountDetailsPage,
            }),
          },
          {
            path: 'payments',
            lazy: async () => ({
              Component: (await import('@/features/payments/PaymentsPage')).PaymentsPage,
            }),
          },
          {
            path: 'payments/:id',
            lazy: async () => ({
              Component: (await import('@/features/payments/details/PaymentDetailsPage')).PaymentDetailsPage,
            }),
          },
          {
            path: 'ledger',
            lazy: async () => ({ Component: (await import('@/features/ledger/LedgerPage')).LedgerPage }),
          },
          {
            path: 'fraud',
            lazy: async () => ({ Component: (await import('@/features/fraud/FraudPage')).FraudPage }),
          },
          {
            path: 'reconciliation',
            lazy: async () => ({
              Component: (await import('@/features/reconciliation/ReconciliationPage')).ReconciliationPage,
            }),
          },
          {
            path: 'notifications',
            lazy: async () => ({
              Component: (await import('@/features/notifications/NotificationsPage')).NotificationsPage,
            }),
          },
          { path: '*', Component: NotFoundPage },
        ],
      },
    ],
  },
];

import '@fontsource-variable/inter';
import '@/styles/globals.css';

import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter, RouterProvider } from 'react-router';

import { createQueryClient } from '@/api/queryClient';
import { AppProviders } from '@/app/providers/AppProviders';
import { routes } from '@/app/router/routes';

const root = document.getElementById('root');
if (!root) {
  throw new Error('index.html has no element with the ID "root"');
}

createRoot(root).render(
  <StrictMode>
    <AppProviders queryClient={createQueryClient()}>
      <RouterProvider router={createBrowserRouter(routes)} />
    </AppProviders>
  </StrictMode>,
);

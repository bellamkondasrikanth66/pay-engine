import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { LazyMotion, MotionConfig } from 'motion/react';
import type { ReactNode } from 'react';

import { Toaster } from '@/components/ui/sonner';

import { ThemeProvider } from './ThemeProvider';

/** The first page does not have to wait for the animations. */
const loadMotion = () => import('./motionFeatures').then((module) => module.default);

export function AppProviders({ queryClient, children }: { queryClient: QueryClient; children: ReactNode }) {
  return (
    <QueryClientProvider client={queryClient}>
      <ThemeProvider>
        <LazyMotion features={loadMotion} strict>
          <MotionConfig reducedMotion="user" transition={{ duration: 0.18, ease: 'easeOut' }}>
            {children}
            <Toaster />
          </MotionConfig>
        </LazyMotion>
      </ThemeProvider>
    </QueryClientProvider>
  );
}

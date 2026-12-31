import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  ArrowLeftRightIcon,
  BellIcon,
  BookOpenIcon,
  type LucideIcon,
  RotateCwIcon,
  ScaleIcon,
  ShieldAlertIcon,
} from 'lucide-react';

import { useTheme } from '@/app/providers/theme';
import { Notice } from '@/components/shared/Notice';
import { Button } from '@/components/ui/button';

import darkPreview from './images/dashboard-dark.jpg';
import lightPreview from './images/dashboard-light.jpg';
import { EntryHeader } from './EntryHeader';
import { launchDemo, openDevelopmentWorkspace, type Session } from './session';
import { describeDemoError, REPOSITORY_URL } from './text';

const HIGHLIGHTS: { icon: LucideIcon; title: string; text: string }[] = [
  {
    icon: ArrowLeftRightIcon,
    title: 'Virtual Payments',
    text: 'Transfer and refund money between accounts. Sending a request twice never pays twice.',
  },
  {
    icon: BookOpenIcon,
    title: 'Double-Entry Ledger',
    text: 'Every transfer is a debit and an equal credit, in entries that nobody can change.',
  },
  {
    icon: ShieldAlertIcon,
    title: 'Fraud Detection',
    text: 'Rules score each payment before money moves, and explain why they stop one.',
  },
  {
    icon: ScaleIcon,
    title: 'Automated Reconciliation',
    text: 'Payments and ledger are compared with each other, record by record.',
  },
  {
    icon: BellIcon,
    title: 'Event-Driven Notifications',
    text: 'Services tell each other what happened through Kafka, and customers are informed.',
  },
  {
    icon: RotateCwIcon,
    title: 'Payment Recovery',
    text: 'A payment that is interrupted continues by itself until its outcome is certain.',
  },
];

const ENDINGS = {
  expired: 'Your demo has ended. Launch a new one to continue with a fresh workspace.',
  left: 'You have left the demo. Its workspace is closed.',
};

export function WelcomePage({ session }: { session: Extract<Session, { kind: 'none' }> }) {
  const client = useQueryClient();
  const { theme } = useTheme();
  const launch = useMutation({ mutationFn: () => launchDemo(client) });

  return (
    <>
      <EntryHeader />
      <main id="content" className="page-width overflow-x-clip pt-10 pb-14 sm:pt-14 wide:pt-18">
        <title>PayEngine</title>
        <div className="grid items-center gap-x-14 gap-y-10 wide:grid-cols-[minmax(0,27rem)_minmax(0,1fr)]">
          <div>
            <p className="font-semibold text-brand-text">Interactive Sandbox</p>
            <h1 className="mt-3 text-[2.5rem] leading-[1.08] font-bold tracking-[-0.045em] sm:text-[3.25rem]">
              Explore PayEngine
            </h1>
            <p className="mt-4 max-w-lg text-lg leading-7 text-muted-foreground">
              Experience distributed payment processing, fraud detection and financial reconciliation using
              virtual money.
            </p>
            <div className="mt-7 flex flex-wrap gap-3">
              <Button className="h-11.5 px-5.5" disabled={launch.isPending} onClick={() => launch.mutate()}>
                {launch.isPending ? 'Launching' : 'Launch Interactive Demo'}
              </Button>
              <Button variant="outline" className="h-11.5 px-5.5" asChild>
                <a href={REPOSITORY_URL} target="_blank" rel="noreferrer">
                  View Source Code
                </a>
              </Button>
            </div>
            {launch.isError ? (
              <Notice kind="error" live className="mt-5 max-w-lg">
                {describeDemoError(launch.error, 'launched')}
              </Notice>
            ) : (
              session.ended && (
                <Notice live className="mt-5 max-w-lg">
                  {ENDINGS[session.ended]}
                </Notice>
              )
            )}
            <p className="mt-5 max-w-lg text-sm text-muted-foreground">
              All transactions use virtual money. No registration or real financial information is required.
            </p>
            {session.developmentAccess && (
              <p className="mt-2 text-sm text-muted-foreground">
                This computer has a development workspace.{' '}
                <Button
                  variant="link"
                  size="link"
                  className="text-sm"
                  onClick={() => void openDevelopmentWorkspace(client)}
                >
                  Open it
                </Button>
              </p>
            )}
          </div>

          {/* On wide screens, the picture runs out of the page. Only its beginning has to be readable. */}
          <div className="animate-in overflow-hidden rounded-xl border bg-card shadow-overlay duration-500 fade-in slide-in-from-bottom-3 wide:-mr-24">
            <img
              src={theme === 'dark' ? darkPreview : lightPreview}
              width={2040}
              height={1260}
              alt="The PayEngine dashboard with payment volume, balances, recent payments and fraud alerts"
              className="block h-auto w-full"
            />
          </div>
        </div>

        <ul className="mt-12 grid gap-px overflow-hidden rounded-xl border bg-border shadow-card sm:grid-cols-2 wide:mt-16 wide:grid-cols-3">
          {HIGHLIGHTS.map(({ icon: Icon, title, text }) => (
            <li key={title} className="bg-card p-5 sm:p-6">
              <h2 className="flex items-center gap-2.5 font-semibold">
                <Icon className="size-4.5 text-brand-text" aria-hidden="true" />
                {title}
              </h2>
              <p className="mt-1.5 text-sm text-muted-foreground">{text}</p>
            </li>
          ))}
        </ul>
      </main>
    </>
  );
}

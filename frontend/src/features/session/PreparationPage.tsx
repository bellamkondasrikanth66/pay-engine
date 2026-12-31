import { useMutation, useQueryClient } from '@tanstack/react-query';
import { CheckIcon, LoaderCircleIcon } from 'lucide-react';

import { Notice } from '@/components/shared/Notice';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

import { EntryHeader } from './EntryHeader';
import { exitDemo, resetDemo, type VisitorSession } from './session';
import { describeDemoError, STAGES } from './text';

/** Shows which step the backend is working on. */
export function PreparationPage({ session }: { session: VisitorSession }) {
  const client = useQueryClient();
  const exit = useMutation({ mutationFn: () => exitDemo(client) });
  const again = useMutation({ mutationFn: () => resetDemo(client) });
  const failed = session.status === 'FAILED';
  const current = Math.max(
    0,
    STAGES.findIndex(({ stage }) => stage === session.stage),
  );
  const problem = exit.error ?? again.error;

  return (
    <>
      <EntryHeader />
      <main className="page-width flex justify-center py-16 sm:py-24">
        <title>Preparing your sandbox · PayEngine</title>
        <div className="w-full max-w-md">
          <h1 className="text-2xl font-semibold tracking-[-0.03em]">
            {failed ? 'Your sandbox could not be prepared' : 'Preparing your sandbox'}
          </h1>
          <p className="mt-2 text-muted-foreground">
            {failed
              ? 'Nothing is lost, because nothing was opened yet. Try again in a moment.'
              : 'The services open accounts and make the first payments for you. This takes a few seconds.'}
          </p>

          {!failed && (
            <>
              <ol className="mt-8 divide-y rounded-xl border bg-card shadow-card">
                {STAGES.map(({ stage, text }, index) => (
                  <li
                    key={stage}
                    aria-current={index === current ? 'step' : undefined}
                    className={cn(
                      'flex h-13 items-center gap-3 px-5 transition-colors',
                      index === current ? 'font-medium' : 'text-muted-foreground',
                    )}
                  >
                    <StageIcon state={index < current ? 'done' : index === current ? 'current' : 'open'} />
                    {text}
                  </li>
                ))}
              </ol>
              <p role="status" className="sr-only">
                {STAGES[current]?.text}
              </p>
            </>
          )}
          {problem && (
            <Notice kind="error" live className="mt-6">
              {describeDemoError(problem, exit.error ? 'ended' : 'reset')}
            </Notice>
          )}
          <div className="mt-6 flex gap-3">
            {failed && (
              <Button disabled={again.isPending} onClick={() => again.mutate()}>
                {again.isPending ? 'Trying again' : 'Try again'}
              </Button>
            )}
            <Button
              variant={failed ? 'outline' : 'ghost'}
              className={failed ? undefined : '-ml-4.5'}
              disabled={exit.isPending}
              onClick={() => exit.mutate()}
            >
              {failed ? 'Exit Demo' : 'Cancel'}
            </Button>
          </div>
        </div>
      </main>
    </>
  );
}

function StageIcon({ state }: { state: 'done' | 'current' | 'open' }) {
  if (state === 'done') {
    return <CheckIcon className="size-4 text-success" aria-label="Done:" />;
  }
  if (state === 'current') {
    return <LoaderCircleIcon className="size-4 animate-spin text-primary" aria-hidden="true" />;
  }
  return (
    <span className="flex size-4 items-center justify-center" aria-hidden="true">
      <span className="size-1.5 rounded-full bg-border" />
    </span>
  );
}

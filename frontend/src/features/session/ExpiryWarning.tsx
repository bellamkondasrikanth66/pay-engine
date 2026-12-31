import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';

import { Notice } from '@/components/shared/Notice';
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Button } from '@/components/ui/button';

import { extendDemo, showEnd, type VisitorSession } from './session';
import { describeDemoError, formatTimeLeft } from './text';
import { useExtensionByActivity, useSecondsUntil } from './useSession';

const WARNING_SECONDS = 120;

/** Warns before the session ends, and leaves the workspace as soon as it has. */
export function ExpiryWarning({ session, onExit }: { session: VisitorSession; onExit: () => void }) {
  const client = useQueryClient();
  const left = useSecondsUntil(session.expiresAt);
  const [closedFor, setClosedFor] = useState<number | null>(null);
  const extension = useMutation({ mutationFn: () => extendDemo(client) });
  // Nobody can go on after the longest time that a demo may take.
  const canContinue = session.endsAt - session.expiresAt > 1000;
  const expired = left <= 0;
  const warning = left <= WARNING_SECONDS && closedFor !== session.expiresAt;

  useExtensionByActivity(canContinue && !warning && !expired);
  useEffect(() => {
    if (expired) {
      void showEnd(client, 'expired');
    }
  }, [client, expired]);

  return (
    <AlertDialog open={warning} onOpenChange={(open) => !open && setClosedFor(session.expiresAt)}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>
            {canContinue ? 'Are you still there?' : 'Your demo is about to end'}
          </AlertDialogTitle>
          <AlertDialogDescription asChild>
            <div className="space-y-2">
              <p>
                Your demo ends in{' '}
                <span role="timer" className="font-semibold text-foreground tabular-nums">
                  {formatTimeLeft(left)}
                </span>
                {canContinue
                  ? ', because you have been inactive for a while.'
                  : ', because it has reached its maximum duration.'}
              </p>
              <p>
                Its accounts and payments are then no longer available. You can launch a new demo at any time.
              </p>
            </div>
          </AlertDialogDescription>
        </AlertDialogHeader>
        {extension.isError && (
          <Notice kind="error" live>
            {describeDemoError(extension.error, 'continued')}
          </Notice>
        )}
        <AlertDialogFooter>
          <Button variant="outline" onClick={onExit}>
            Exit Demo
          </Button>
          {canContinue ? (
            <Button disabled={extension.isPending} onClick={() => extension.mutate()}>
              {extension.isPending ? 'Continuing' : 'Continue Demo'}
            </Button>
          ) : (
            <Button onClick={() => setClosedFor(session.expiresAt)}>Use the remaining time</Button>
          )}
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

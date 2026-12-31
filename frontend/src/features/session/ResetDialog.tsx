import { useMutation, useQueryClient } from '@tanstack/react-query';

import { Notice } from '@/components/shared/Notice';
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { Button } from '@/components/ui/button';
import { useReturnFocus } from '@/hooks/useReturnFocus';

import { resetDemo } from './session';
import { describeDemoError } from './text';

/** Stays open until the answer is there, so that a failed reset does not look like a new workspace. */
export function ResetDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const client = useQueryClient();
  const reset = useMutation({ mutationFn: () => resetDemo(client) });
  const returnFocus = useReturnFocus();

  function close() {
    if (!reset.isPending) {
      reset.reset();
      onClose();
    }
  }

  return (
    <AlertDialog open={open} onOpenChange={(next) => !next && close()}>
      <AlertDialogContent {...returnFocus}>
        <AlertDialogHeader>
          <AlertDialogTitle>Reset the demo?</AlertDialogTitle>
          <AlertDialogDescription asChild>
            <div className="space-y-2">
              <p>A fresh demo workspace opens, with new accounts and their starting balances.</p>
              <p>
                You lose access to this workspace and everything that you did in it. Your remaining time stays
                the same.
              </p>
            </div>
          </AlertDialogDescription>
        </AlertDialogHeader>
        {reset.isError && (
          <Notice kind="error" live>
            {describeDemoError(reset.error, 'reset')}
          </Notice>
        )}
        <AlertDialogFooter>
          <AlertDialogCancel disabled={reset.isPending}>Cancel</AlertDialogCancel>
          <Button variant="destructive" disabled={reset.isPending} onClick={() => reset.mutate()}>
            {reset.isPending ? 'Resetting' : 'Reset Demo'}
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

import { LoaderCircleIcon, PlayIcon } from 'lucide-react';
import { useState } from 'react';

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

import type { Simulation } from './api';
import { ExecutionLabel } from './ExecutionLabel';
import { explain } from './scenarios';
import { EXECUTION_TYPES } from './status';
import { useStartSimulation } from './useStartSimulation';

type RunButtonProps = {
  simulation: Simulation;
  /** It cannot be started at the moment. The page says why. */
  disabled: boolean;
  size?: 'default' | 'sm';
  variant?: 'default' | 'outline';
  label?: string;
};

/** Nothing starts before the visitor has confirmed what is going to happen. */
export function RunButton({
  simulation,
  disabled,
  size = 'default',
  variant = 'default',
  label = 'Run Simulation',
}: RunButtonProps) {
  const [open, setOpen] = useState(false);
  const { start, starting, problem } = useStartSimulation(simulation.id);

  async function confirm() {
    if (await start()) {
      setOpen(false);
    }
  }

  return (
    <>
      <Button size={size} variant={variant} disabled={disabled} onClick={() => setOpen(true)}>
        <PlayIcon aria-hidden="true" /> {label}
        <span className="sr-only">: {simulation.title}</span>
      </Button>
      <AlertDialog open={open} onOpenChange={(next) => !starting && setOpen(next)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Run “{simulation.title}”?</AlertDialogTitle>
            <AlertDialogDescription asChild>
              <div className="space-y-3">
                <ExecutionLabel type={simulation.executionType} />
                <p>{EXECUTION_TYPES[simulation.executionType].text}</p>
                <p>
                  <span className="font-medium text-foreground">Financial impact: </span>
                  {explain(simulation.id)?.impact ?? 'Only accounts of this simulation are used.'}
                </p>
                <p>{describeCost(simulation.payments)}</p>
              </div>
            </AlertDialogDescription>
          </AlertDialogHeader>
          {problem && (
            <Notice
              live
              kind={problem.kind === 'unknown' ? 'warning' : 'error'}
              title={problem.kind === 'unknown' ? 'Not confirmed yet' : 'The simulation has not started'}
            >
              <p>{problem.message}</p>
            </Notice>
          )}
          <AlertDialogFooter>
            <AlertDialogCancel disabled={starting}>Cancel</AlertDialogCancel>
            {/* Not an AlertDialogAction, which would close the dialog before there is an answer. */}
            <Button onClick={() => void confirm()} disabled={starting}>
              {starting && <LoaderCircleIcon className="animate-spin" aria-hidden="true" />}
              {starting ? 'Starting' : problem ? 'Try again' : 'Run now'}
            </Button>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}

function describeCost(payments: number): string {
  if (payments === 0) {
    return 'It only reads, and it uses one of your simulations.';
  }
  return `It uses virtual money in separate accounts, one of your simulations and ${payments} of the 100 payments of your workspace. It cannot be stopped once it has begun.`;
}

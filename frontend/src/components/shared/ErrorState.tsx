import { RotateCwIcon } from 'lucide-react';

import { ApiError, describeError } from '@/api/errors';
import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

import { CorrelationReference } from './CorrelationReference';

type ErrorStateProps = {
  /** What could not be shown, as in "Payments could not be loaded." */
  title: string;
  error: unknown;
  onRetry?: () => void;
  retrying?: boolean;
  className?: string;
};

export function ErrorState({ title, error, onRetry, retrying = false, className }: ErrorStateProps) {
  return (
    <div
      role="alert"
      className={cn('flex flex-col items-center justify-center px-6 py-10 text-center', className)}
    >
      <p className="font-medium">{title}</p>
      <p className="mt-1 max-w-md text-sm text-muted-foreground">{describeError(error)}</p>
      {onRetry && (
        <Button variant="outline" size="sm" className="mt-4" onClick={onRetry} disabled={retrying}>
          <RotateCwIcon aria-hidden="true" /> {retrying ? 'Trying again' : 'Try again'}
        </Button>
      )}
      {error instanceof ApiError && <CorrelationReference id={error.correlationId} className="mt-3" />}
    </div>
  );
}

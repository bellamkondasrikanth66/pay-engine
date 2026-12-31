import type { ReactNode } from 'react';

import { Label } from '@/components/ui/label';

type FormFieldProps = {
  id: string;
  label: string;
  error?: string;
  hint?: ReactNode;
  optional?: boolean;
  children: (attributes: {
    id: string;
    'aria-invalid': boolean;
    'aria-describedby': string | undefined;
  }) => ReactNode;
};

/** Connects a label, a hint and an error with their control. */
export function FormField({ id, label, error, hint, optional = false, children }: FormFieldProps) {
  const message = `${id}-message`;
  return (
    <div className="space-y-1.5">
      <Label htmlFor={id}>
        {label}
        {optional && <span className="font-normal text-muted-foreground">Optional</span>}
      </Label>
      {children({
        id,
        'aria-invalid': Boolean(error),
        'aria-describedby': error || hint ? message : undefined,
      })}
      {(error || hint) && (
        <div
          id={message}
          role={error ? 'alert' : undefined}
          className={error ? 'text-sm text-destructive-text' : 'text-sm text-muted-foreground'}
        >
          {error ?? hint}
        </div>
      )}
    </div>
  );
}

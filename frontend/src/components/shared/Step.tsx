import type { ReactNode } from 'react';

/**
 * One step of a dialog. It takes the focus when it appears, because the button that led to it is
 * gone, and a screen reader then starts to read here.
 */
export function Step({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div
      role="group"
      aria-label={label}
      tabIndex={-1}
      ref={focus}
      className="flex min-h-0 flex-1 animate-in flex-col duration-200 outline-none slide-in-from-right-3"
    >
      {children}
    </div>
  );
}

const focus = (element: HTMLElement | null) => element?.focus({ preventScroll: true });

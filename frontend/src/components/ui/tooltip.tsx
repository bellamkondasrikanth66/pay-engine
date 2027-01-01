import { Tooltip as TooltipPrimitive } from 'radix-ui';
import { type FocusEvent, type ReactNode, useState } from 'react';

type TooltipProps = { content: ReactNode; children: ReactNode };

/** Explains a control as soon as it has the pointer or the focus. It must not contain anything essential. */
export function Tooltip({ content, children }: TooltipProps) {
  const [open, setOpen] = useState(false);

  /** The focus can scroll the page, and scrolling closes a tooltip. So it opens once more after that. */
  function openAfterScrolling({ currentTarget: trigger }: FocusEvent<HTMLButtonElement>) {
    if (trigger.matches(':focus-visible')) {
      window.setTimeout(() => document.activeElement === trigger && setOpen(true), 100);
    }
  }

  return (
    <TooltipPrimitive.Provider delayDuration={300}>
      <TooltipPrimitive.Root open={open} onOpenChange={setOpen}>
        <TooltipPrimitive.Trigger asChild onFocus={openAfterScrolling}>
          {children}
        </TooltipPrimitive.Trigger>
        {/* Within the landmark of the page, where a screen reader looks for the content. */}
        <TooltipPrimitive.Portal container={document.querySelector('main')}>
          <TooltipPrimitive.Content
            sideOffset={6}
            collisionPadding={12}
            className="z-50 max-w-80 rounded-md border bg-popover px-2.5 py-1.5 text-sm wrap-anywhere text-popover-foreground shadow-overlay data-[state=closed]:animate-out data-[state=closed]:fade-out-0 data-[state=delayed-open]:animate-in data-[state=delayed-open]:fade-in-0"
          >
            {content}
          </TooltipPrimitive.Content>
        </TooltipPrimitive.Portal>
      </TooltipPrimitive.Root>
    </TooltipPrimitive.Provider>
  );
}

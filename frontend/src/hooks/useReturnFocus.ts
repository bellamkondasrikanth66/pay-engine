import { useRef } from 'react';

/**
 * Gives the focus back to whatever had it before a dialog opened. Radix does this only for its own
 * trigger, and most dialogs here are opened by something else. If that is gone, such as the button
 * for a refund that was made, the content of the page is the next best place.
 */
export function useReturnFocus() {
  const previous = useRef<Element | null>(null);
  return {
    onOpenAutoFocus: (event: Event) => {
      const dialog = event.currentTarget;
      if (!(dialog instanceof Node && dialog.contains(document.activeElement))) {
        previous.current = document.activeElement;
      }
    },
    onCloseAutoFocus: (event: Event) => {
      event.preventDefault();
      const target =
        previous.current?.isConnected && previous.current !== document.body
          ? previous.current
          : document.getElementById('content');
      if (target instanceof HTMLElement) {
        target.focus({ preventScroll: true });
      }
    },
  };
}

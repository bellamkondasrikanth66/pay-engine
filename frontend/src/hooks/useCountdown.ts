import { useEffect, useState } from 'react';

/** Counts whole seconds down to zero. A new "start" value begins again. */
export function useCountdown(seconds: number | null, start: unknown): number {
  const [counted, setCounted] = useState({ start, left: seconds ?? 0 });
  if (counted.start !== start) {
    setCounted({ start, left: seconds ?? 0 });
  }
  const { left } = counted;
  useEffect(() => {
    if (left <= 0) {
      return;
    }
    const timer = window.setTimeout(() => setCounted((state) => ({ ...state, left: state.left - 1 })), 1000);
    return () => window.clearTimeout(timer);
  }, [left]);
  return left;
}

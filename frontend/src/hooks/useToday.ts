import { useEffect, useState } from 'react';

import { toDateInput } from '@/lib/dates';

/** The current day as text. It changes at midnight, even if the page stays open. */
export function useToday(): string {
  const [today, setToday] = useState(() => toDateInput(new Date()));
  useEffect(() => {
    const timer = window.setInterval(() => setToday(toDateInput(new Date())), 30_000);
    return () => window.clearInterval(timer);
  }, []);
  return today;
}

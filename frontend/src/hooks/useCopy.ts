import { useEffect, useRef, useState } from 'react';
import { toast } from 'sonner';

/** Copies text and reports success for a moment. */
export function useCopy() {
  const [copied, setCopied] = useState(false);
  const timer = useRef<number>(undefined);
  useEffect(() => () => window.clearTimeout(timer.current), []);

  async function copy(text: string) {
    try {
      await navigator.clipboard.writeText(text);
      setCopied(true);
      window.clearTimeout(timer.current);
      timer.current = window.setTimeout(() => setCopied(false), 1500);
    } catch {
      toast.error('The browser did not allow copying.');
    }
  }

  return { copied, copy };
}

import { XIcon } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';

import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';

type SearchInputProps = {
  value: string;
  onChange: (value: string) => void;
  placeholder: string;
  label: string;
  className?: string;
};

const DELAY_MS = 350;

/** Reports a value only after a pause, so that not every key causes a request. */
export function SearchInput({ value, onChange, placeholder, label, className }: SearchInputProps) {
  const [text, setText] = useState(value);
  const [reported, setReported] = useState(value);
  const [known, setKnown] = useState(value);
  const timer = useRef<number>(undefined);

  // The value can also change elsewhere, for example with "Clear filters" or the back button.
  if (value !== known) {
    setKnown(value);
    // Our own value comes back a little later. The user may have continued to type by then.
    if (value !== reported) {
      setReported(value);
      setText(value);
    }
  }

  useEffect(() => () => window.clearTimeout(timer.current), []);

  function change(next: string, delay = DELAY_MS) {
    setText(next);
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => {
      setReported(next.trim());
      onChange(next.trim());
    }, delay);
  }

  return (
    <div className={cn('relative', className)}>
      <Input
        type="text"
        role="searchbox"
        autoComplete="off"
        spellCheck={false}
        value={text}
        placeholder={placeholder}
        aria-label={label}
        onChange={(event) => change(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === 'Enter') {
            change(text, 0);
          }
        }}
        className={cn(text && 'pr-9')}
      />
      {text && (
        <button
          type="button"
          aria-label="Clear search"
          onClick={() => change('', 0)}
          className="focus-ring absolute top-1/2 right-2 -translate-y-1/2 rounded-sm p-1 text-muted-foreground hover:text-foreground"
        >
          <XIcon className="size-4" />
        </button>
      )}
    </div>
  );
}

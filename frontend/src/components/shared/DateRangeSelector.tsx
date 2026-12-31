import { CheckIcon, ChevronDownIcon } from 'lucide-react';
import { useId, useState } from 'react';

import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { addDays, toDateInput } from '@/lib/dates';
import { customRange, type DateRange, presetRange, PRESETS } from '@/lib/dateRange';
import { cn } from '@/lib/utils';

type DateRangeSelectorProps = { value: DateRange; onChange: (range: DateRange) => void };

export function DateRangeSelector({ value, onChange }: DateRangeSelectorProps) {
  const [open, setOpen] = useState(false);

  function choose(range: DateRange | null | undefined) {
    if (range) {
      onChange(range);
      setOpen(false);
    }
  }

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button variant="outline" aria-label={`Date range: ${value.label}`} className="max-sm:flex-1">
          {value.label} <ChevronDownIcon aria-hidden="true" />
        </Button>
      </PopoverTrigger>
      <PopoverContent align="end" className="w-72 p-0">
        <ul className="p-1.5" aria-label="Date ranges">
          {PRESETS.map(({ key, label }) => (
            <li key={key}>
              <button
                type="button"
                aria-pressed={value.key === key}
                onClick={() => choose(presetRange(key))}
                className="focus-ring flex h-9 w-full items-center justify-between rounded-md px-2.5 text-left hover:bg-muted"
              >
                {label}
                <CheckIcon
                  aria-hidden="true"
                  className={cn('size-4 text-brand-text', value.key !== key && 'invisible')}
                />
              </button>
            </li>
          ))}
        </ul>
        <CustomRangeForm value={value} onChoose={choose} />
      </PopoverContent>
    </Popover>
  );
}

function CustomRangeForm({ value, onChoose }: { value: DateRange; onChoose: (range?: DateRange) => void }) {
  const id = useId();
  const [first, setFirst] = useState(toDateInput(value.from));
  const [last, setLast] = useState(toDateInput(addDays(value.to, -1)));
  const [error, setError] = useState<string>();
  const today = toDateInput(new Date());

  return (
    <form
      noValidate
      aria-label="Custom range"
      className="grid grid-cols-2 gap-3 border-t p-4"
      onSubmit={(event) => {
        event.preventDefault();
        const result = customRange(first, last);
        setError(result.error);
        onChoose(result.range);
      }}
    >
      <div className="space-y-1">
        <Label htmlFor={`${id}-first`}>From</Label>
        <Input
          id={`${id}-first`}
          type="date"
          max={today}
          value={first}
          onChange={(event) => setFirst(event.target.value)}
          className="px-2 text-sm"
        />
      </div>
      <div className="space-y-1">
        <Label htmlFor={`${id}-last`}>To</Label>
        <Input
          id={`${id}-last`}
          type="date"
          max={today}
          value={last}
          onChange={(event) => setLast(event.target.value)}
          className="px-2 text-sm"
        />
      </div>
      {error && (
        <p role="alert" className="col-span-2 text-sm text-destructive-text">
          {error}
        </p>
      )}
      <Button type="submit" variant="outline" size="sm" className="col-span-2">
        Apply custom range
      </Button>
    </form>
  );
}

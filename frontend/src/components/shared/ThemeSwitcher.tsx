import { MoonIcon, SunIcon } from 'lucide-react';
import * as m from 'motion/react-m';

import { useTheme } from '@/app/providers/theme';
import { cn } from '@/lib/utils';

/** One switch with two sides. The thumb lies under the icon of the current theme. */
export function ThemeSwitcher() {
  const { theme, setTheme } = useTheme();
  const dark = theme === 'dark';

  return (
    <button
      type="button"
      role="switch"
      aria-checked={dark}
      aria-label="Dark theme"
      onClick={() => setTheme(dark ? 'light' : 'dark')}
      className="focus-ring relative flex h-10.5 w-19 shrink-0 items-center rounded-full border bg-toggle-track"
    >
      <m.span
        aria-hidden="true"
        className="absolute left-[3px] size-8.5 rounded-full bg-toggle-thumb shadow-[0_1px_4px_rgb(var(--shadow-color)/0.12)]"
        initial={false}
        animate={{ x: dark ? 34 : 0 }}
      />
      <SunIcon
        aria-hidden="true"
        className={cn('absolute left-3 size-4', dark ? 'text-muted-foreground' : 'text-brand-text')}
      />
      <MoonIcon
        aria-hidden="true"
        className={cn('absolute right-3 size-4', dark ? 'text-brand-text' : 'text-subtle-foreground')}
      />
    </button>
  );
}

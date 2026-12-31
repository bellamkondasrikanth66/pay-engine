import { type ReactNode, useCallback, useEffect, useMemo, useState } from 'react';

import { readStoredTheme, storeTheme, type Theme, ThemeContext, THEME_KEY } from './theme';

const DARK_SYSTEM = '(prefers-color-scheme: dark)';

const systemTheme = (): Theme => (window.matchMedia(DARK_SYSTEM).matches ? 'dark' : 'light');

/** Follows the operating system until the user has chosen a theme, and that choice from then on. */
export function ThemeProvider({ children }: { children: ReactNode }) {
  const [theme, showTheme] = useState<Theme>(() => readStoredTheme() ?? systemTheme());

  useEffect(() => {
    const root = document.documentElement;
    root.classList.toggle('dark', theme === 'dark');
    // The browser colours its own surroundings to match the header.
    const background = getComputedStyle(root).getPropertyValue('--background').trim();
    document.querySelector('meta[name="theme-color"]')?.setAttribute('content', background);
  }, [theme]);

  useEffect(() => {
    const system = window.matchMedia(DARK_SYSTEM);
    const followSystem = () => {
      if (!readStoredTheme()) {
        showTheme(systemTheme());
      }
    };
    const followOtherTab = (event: StorageEvent) => {
      if (event.key === THEME_KEY) {
        showTheme(readStoredTheme() ?? systemTheme());
      }
    };
    system.addEventListener('change', followSystem);
    window.addEventListener('storage', followOtherTab);
    return () => {
      system.removeEventListener('change', followSystem);
      window.removeEventListener('storage', followOtherTab);
    };
  }, []);

  const setTheme = useCallback((next: Theme) => {
    const root = document.documentElement;
    root.classList.add('theme-changing');
    window.setTimeout(() => root.classList.remove('theme-changing'), 250);
    storeTheme(next);
    showTheme(next);
  }, []);

  const state = useMemo(() => ({ theme, setTheme }), [theme, setTheme]);
  return <ThemeContext value={state}>{children}</ThemeContext>;
}

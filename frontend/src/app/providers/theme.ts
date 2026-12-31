import { createContext, use } from 'react';

export type Theme = 'light' | 'dark';

/** The script in index.html reads the same key before the application starts. */
export const THEME_KEY = 'payengine.theme';

export type ThemeState = { theme: Theme; setTheme: (theme: Theme) => void };

export const ThemeContext = createContext<ThemeState | null>(null);

export function useTheme(): ThemeState {
  const state = use(ThemeContext);
  if (!state) {
    throw new Error('useTheme needs a ThemeProvider');
  }
  return state;
}

export function readStoredTheme(): Theme | null {
  try {
    const stored = localStorage.getItem(THEME_KEY);
    return stored === 'light' || stored === 'dark' ? stored : null;
  } catch {
    return null; // The browser does not allow storage. The theme then lasts until the page is closed.
  }
}

export function storeTheme(theme: Theme) {
  try {
    localStorage.setItem(THEME_KEY, theme);
  } catch {
    // See above.
  }
}

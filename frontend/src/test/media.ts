import { vi } from 'vitest';

/** Decides which media queries match, such as a narrow screen. All others do not. */
export function setMediaQueries(matching: Record<string, boolean>) {
  vi.stubGlobal('matchMedia', (media: string) => ({
    media,
    matches: Object.entries(matching).some(([part, matches]) => matches && media.includes(part)),
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
  }));
}

import { Logo } from '@/components/shared/Logo';
import { ThemeSwitcher } from '@/components/shared/ThemeSwitcher';
import { Button } from '@/components/ui/button';

import { GitHubIcon } from './GitHubIcon';
import { REPOSITORY_URL } from './text';

/** For everything that a visitor sees before the dashboard. */
export function EntryHeader() {
  return (
    <header className="border-b bg-background">
      <div className="page-width flex h-16 items-center justify-between compact:h-20.25">
        <Logo />
        <div className="flex items-center gap-2 sm:gap-3">
          <Button variant="ghost" asChild className="max-sm:size-10.5 max-sm:px-0">
            <a href={REPOSITORY_URL} target="_blank" rel="noreferrer">
              <GitHubIcon className="size-5" />
              <span className="max-sm:sr-only">GitHub</span>
            </a>
          </Button>
          <ThemeSwitcher />
        </div>
      </div>
    </header>
  );
}

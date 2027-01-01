import { Link } from 'react-router';

import { Logo } from '@/components/shared/Logo';
import { ThemeSwitcher } from '@/components/shared/ThemeSwitcher';
import { NotificationDropdown } from '@/features/notifications/NotificationDropdown';
import { SessionMenu } from '@/features/session/SessionMenu';

import { MainNavigation } from './MainNavigation';
import { MobileNavigation } from './MobileNavigation';

export function AppHeader() {
  return (
    <header className="sticky top-0 z-30 border-b bg-background">
      <div className="page-width flex h-16 items-center compact:h-20.25">
        <MobileNavigation />
        <Link
          to="/"
          className="focus-ring mr-auto rounded-sm compact:mr-13.5"
          aria-label="PayEngine, overview"
        >
          <Logo />
        </Link>
        <MainNavigation />
        <div className="ml-auto flex items-center gap-2 max-[22.5rem]:gap-1 sm:gap-3">
          <NotificationDropdown />
          <SessionMenu className="hidden sm:block" />
          <ThemeSwitcher />
        </div>
      </div>
    </header>
  );
}

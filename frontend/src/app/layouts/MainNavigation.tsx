import { ChevronDownIcon } from 'lucide-react';
import { Link, NavLink, useLocation } from 'react-router';

import { MAIN_NAVIGATION } from '@/app/router/navigation';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { cn } from '@/lib/utils';

/** How many links stay in the header when there is not enough room for all of them. */
const ALWAYS_VISIBLE = 4;

const item =
  'group relative flex h-full items-center font-medium outline-none whitespace-nowrap transition-colors after:absolute after:inset-x-0 after:bottom-0 after:h-0.5 after:transition-colors';

/** The link is as high as the header, so that it is easy to hit. The focus only surrounds its words. */
const words =
  '-mx-2 flex items-center gap-1 rounded-md px-2 py-1 group-focus-visible:ring-2 group-focus-visible:ring-ring';

const itemColours = (active: boolean) =>
  active
    ? 'text-brand-text after:bg-primary'
    : 'text-muted-foreground hover:text-foreground after:bg-transparent';

export function MainNavigation() {
  const { pathname } = useLocation();
  const overflow = MAIN_NAVIGATION.slice(ALWAYS_VISIBLE);
  const hiddenActive = overflow.some(({ to }) => pathname.startsWith(to));

  return (
    <nav aria-label="Main" className="hidden h-full compact:block">
      <ul className="flex h-full gap-6.5">
        {MAIN_NAVIGATION.map(({ to, label }, index) => (
          <li key={to} className={cn('h-full', index >= ALWAYS_VISIBLE && 'hidden wide:block')}>
            <NavLink to={to} end={to === '/'} className={({ isActive }) => cn(item, itemColours(isActive))}>
              <span className={words}>{label}</span>
            </NavLink>
          </li>
        ))}
        <li className="h-full wide:hidden">
          <DropdownMenu>
            <DropdownMenuTrigger className={cn(item, itemColours(hiddenActive))}>
              <span className={words}>
                More <ChevronDownIcon className="size-4" aria-hidden="true" />
              </span>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="start">
              {overflow.map(({ to, label }) => (
                <DropdownMenuItem key={to} asChild>
                  <Link to={to} aria-current={pathname.startsWith(to) ? 'page' : undefined}>
                    {label}
                  </Link>
                </DropdownMenuItem>
              ))}
            </DropdownMenuContent>
          </DropdownMenu>
        </li>
      </ul>
    </nav>
  );
}

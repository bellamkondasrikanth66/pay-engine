import { MenuIcon } from 'lucide-react';
import { useState } from 'react';
import { NavLink } from 'react-router';

import { MAIN_NAVIGATION } from '@/app/router/navigation';
import { SandboxBadge } from '@/components/shared/SandboxBadge';
import { Button } from '@/components/ui/button';
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
  SheetTrigger,
} from '@/components/ui/sheet';
import { cn } from '@/lib/utils';

export function MobileNavigation() {
  const [open, setOpen] = useState(false);

  return (
    <Sheet open={open} onOpenChange={setOpen}>
      <SheetTrigger asChild>
        <Button
          variant="ghost"
          size="icon-lg"
          className="-ml-2.5 compact:hidden"
          aria-label="Open navigation"
        >
          <MenuIcon className="size-5" />
        </Button>
      </SheetTrigger>
      <SheetContent side="left" className="w-72">
        <SheetHeader>
          <SheetTitle>PayEngine</SheetTitle>
          <SheetDescription className="sr-only">All pages of the application</SheetDescription>
        </SheetHeader>
        <nav aria-label="Main" className="px-3">
          <ul className="space-y-1">
            {[...MAIN_NAVIGATION, { to: '/notifications', label: 'Notifications' }].map(({ to, label }) => (
              <li key={to}>
                <NavLink
                  to={to}
                  end={to === '/'}
                  onClick={() => setOpen(false)}
                  className={({ isActive }) =>
                    cn(
                      'focus-ring flex h-11 items-center rounded-lg px-3 font-medium',
                      isActive
                        ? 'bg-brand-tint text-brand-text'
                        : 'text-muted-foreground hover:bg-muted hover:text-foreground',
                    )
                  }
                >
                  {label}
                </NavLink>
              </li>
            ))}
          </ul>
        </nav>
        <div className="mt-auto p-6">
          <SandboxBadge />
        </div>
      </SheetContent>
    </Sheet>
  );
}

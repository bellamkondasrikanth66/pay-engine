import { Maximize2Icon } from 'lucide-react';

import { useTheme } from '@/app/providers/theme';
import { Dialog, DialogContent, DialogDescription, DialogTitle, DialogTrigger } from '@/components/ui/dialog';

import darkPicture from './images/dashboard-dark.jpg';
import lightPicture from './images/dashboard-light.jpg';

/** The complete overview page in the current theme. A click shows it larger. */
export function DashboardPreview() {
  const { theme } = useTheme();
  const picture = {
    src: theme === 'dark' ? darkPicture : lightPicture,
    alt: 'The PayEngine dashboard with payment volume, payment status and recent payments',
    width: 2256,
    height: 2211,
  };

  return (
    <Dialog>
      <DialogTrigger className="group focus-ring relative block w-full animate-in cursor-zoom-in rounded-xl duration-500 fade-in slide-in-from-bottom-3">
        <span className="sr-only">Enlarge the picture: </span>
        <img
          {...picture}
          className="block h-auto w-full rounded-xl border bg-card object-contain shadow-overlay"
        />
        <span
          aria-hidden="true"
          className="absolute top-3 right-3 rounded-md border bg-card p-2 opacity-0 shadow-card transition-opacity group-hover:opacity-100 group-focus-visible:opacity-100"
        >
          <Maximize2Icon className="size-4" />
        </span>
      </DialogTrigger>
      <DialogContent className="grid-rows-[auto_minmax(0,1fr)] gap-0 overflow-hidden p-0 sm:max-w-[min(calc(100%-2rem),94rem)]">
        <div className="border-b py-4 pr-14 pl-5">
          <DialogTitle>Dashboard preview</DialogTitle>
          <DialogDescription className="sr-only">
            The overview page of PayEngine with synthetic data. Scroll to see all of it.
          </DialogDescription>
        </div>
        {/* On a small screen, the picture stays wide enough to be read and scrolls inside of the dialog. */}
        <div
          role="region"
          aria-label="Enlarged picture"
          tabIndex={0}
          className="overflow-auto overscroll-contain outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset"
        >
          <img {...picture} className="block h-auto w-full min-w-3xl object-contain" />
        </div>
      </DialogContent>
    </Dialog>
  );
}

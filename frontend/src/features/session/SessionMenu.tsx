import { ChevronDownIcon, LogOutIcon, RotateCcwIcon } from 'lucide-react';
import { type ReactNode, useRef } from 'react';

import { SandboxBadge } from '@/components/shared/SandboxBadge';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { cn } from '@/lib/utils';

import { GitHubIcon } from './GitHubIcon';
import { formatTimeLeft, REPOSITORY_URL } from './text';
import { useSecondsUntil, useSessionControls } from './useSession';

/** The Sandbox indicator in the header. It reminds everybody that no real money is involved. */
export function SessionMenu({ className }: { className?: string }) {
  const { session, askForReset, exit } = useSessionControls();
  const trigger = useRef<HTMLButtonElement>(null);
  const resetChosen = useRef(false);

  /** The dialog opens after the menu has closed, so that it can give the focus back to the button. */
  function onCloseAutoFocus(event: Event) {
    if (resetChosen.current) {
      resetChosen.current = false;
      event.preventDefault();
      trigger.current?.focus();
      askForReset();
    }
  }

  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        ref={trigger}
        className={cn('focus-ring group rounded-full', className)}
        title="Simulated payments with virtual money"
      >
        <SandboxBadge>
          <ChevronDownIcon
            className="-mr-0.5 size-3.5 transition-transform group-data-[state=open]:rotate-180"
            aria-hidden="true"
          />
        </SandboxBadge>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" sideOffset={8} className="w-64" onCloseAutoFocus={onCloseAutoFocus}>
        <DropdownMenuLabel className="px-2.5 py-2 font-normal">
          {session.kind === 'visitor' ? (
            <DemoStatus endsAt={session.endsAt} />
          ) : (
            <Status title="Development workspace" detail="The records of this computer" />
          )}
        </DropdownMenuLabel>
        <DropdownMenuSeparator />
        {session.kind === 'visitor' && (
          <DropdownMenuItem onSelect={() => (resetChosen.current = true)}>
            <RotateCcwIcon aria-hidden="true" /> Reset Demo
          </DropdownMenuItem>
        )}
        <DropdownMenuItem asChild>
          <a href={REPOSITORY_URL} target="_blank" rel="noreferrer">
            <GitHubIcon className="size-4 text-muted-foreground" /> View GitHub
          </a>
        </DropdownMenuItem>
        <DropdownMenuSeparator />
        <DropdownMenuItem onSelect={exit}>
          <LogOutIcon aria-hidden="true" /> {session.kind === 'visitor' ? 'Exit Demo' : 'Leave workspace'}
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

function DemoStatus({ endsAt }: { endsAt: number }) {
  const left = useSecondsUntil(endsAt);
  return (
    <Status
      title="Demo active"
      detail={
        <>
          <span className="tabular-nums">{formatTimeLeft(left)}</span> remaining. It ends earlier if you are
          inactive.
        </>
      }
    />
  );
}

function Status({ title, detail }: { title: string; detail: ReactNode }) {
  return (
    <>
      <p className="flex items-center gap-2 font-semibold">
        <span className="size-2 rounded-full bg-success" aria-hidden="true" />
        {title}
      </p>
      <p className="mt-0.5 text-sm text-muted-foreground">{detail}</p>
    </>
  );
}

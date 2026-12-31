import { cn } from '@/lib/utils';

export function Skeleton({ className }: { className?: string }) {
  return <div aria-hidden="true" className={cn('animate-pulse rounded-md bg-muted', className)} />;
}

/** Placeholder rows with roughly the height of the real ones, so that the page does not jump. */
export function LoadingRows({ rows = 5 }: { rows?: number }) {
  return (
    <div role="status" aria-label="Loading" className="divide-y border-t">
      {Array.from({ length: rows }, (_, index) => (
        <div key={index} className="flex h-12.75 items-center gap-8 px-4 sm:px-6">
          <Skeleton className="h-4 w-24" />
          <Skeleton className="h-4 w-20" />
          <Skeleton className="hidden h-4 w-40 sm:block" />
          <Skeleton className="ml-auto h-4 w-16" />
        </div>
      ))}
    </div>
  );
}

export function LoadingPage() {
  return (
    <div role="status" aria-label="Loading">
      <Skeleton className="mb-6 h-10 w-48" />
      <Skeleton className="h-96 w-full rounded-xl" />
    </div>
  );
}

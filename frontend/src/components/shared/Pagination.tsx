import { ChevronLeftIcon, ChevronRightIcon } from 'lucide-react';

import { Button } from '@/components/ui/button';

type PaginationProps = {
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  onPageChange: (page: number) => void;
  /** Names the items, as in "payments" */
  label: string;
};

export function Pagination({ page, size, totalElements, totalPages, onPageChange, label }: PaginationProps) {
  if (totalElements === 0) {
    return null;
  }
  const first = page * size + 1;
  const last = Math.min(totalElements, first + size - 1);
  const count = totalElements.toLocaleString('en-US');

  return (
    <nav
      aria-label={`Pages of ${label}`}
      className="flex items-center justify-between gap-4 border-t px-4 py-3 text-sm sm:px-6"
    >
      <p className="text-muted-foreground tabular-nums" aria-live="polite">
        {first > last ? `${count} ${label}` : `${first}–${last} of ${count} ${label}`}
      </p>
      <div className="flex items-center gap-2">
        <Button
          variant="outline"
          size="icon"
          aria-label="Previous page"
          disabled={page === 0}
          onClick={() => onPageChange(page - 1)}
        >
          <ChevronLeftIcon />
        </Button>
        <Button
          variant="outline"
          size="icon"
          aria-label="Next page"
          disabled={page + 1 >= totalPages}
          onClick={() => onPageChange(page + 1)}
        >
          <ChevronRightIcon />
        </Button>
      </div>
    </nav>
  );
}

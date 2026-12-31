import { type ColumnDef, type RowData, tableFeatures, useTable } from '@tanstack/react-table';
import type { ReactNode } from 'react';

import { useIsNarrow } from '@/hooks/useMediaQuery';
import { cn } from '@/lib/utils';

/** The services sort and divide all lists into pages, so the table only shows rows. */
const features = tableFeatures({});

export type Column<T extends RowData> = ColumnDef<typeof features, T> & {
  meta?: { align?: 'right'; className?: string };
};

type DataTableProps<T extends RowData> = {
  /** Describes the table to screen readers. */
  caption: string;
  columns: Column<T>[];
  rows: T[];
  rowKey: (row: T) => string;
  /** On narrow screens, each row becomes one of these instead. */
  renderCard: (row: T) => ReactNode;
  /** The rows belong to an earlier request while the next one is on its way. */
  stale?: boolean;
};

export function DataTable<T extends RowData>({
  caption,
  columns,
  rows,
  rowKey,
  renderCard,
  stale = false,
}: DataTableProps<T>) {
  const narrow = useIsNarrow();
  const table = useTable({ features, columns, data: rows, getRowId: rowKey });
  const fade = cn('transition-opacity', stale && 'opacity-60');

  if (narrow) {
    return (
      <ul aria-label={caption} aria-busy={stale} className={cn('divide-y border-t', fade)}>
        {rows.map((row) => (
          <li key={rowKey(row)} className="relative px-4 py-3.5 active:bg-hover">
            {renderCard(row)}
          </li>
        ))}
      </ul>
    );
  }

  return (
    // "relative" keeps hidden labels inside, which would otherwise make the whole page wider.
    <div className="relative overflow-x-auto">
      <table className={cn('w-full border-collapse text-left', fade)} aria-busy={stale}>
        <caption className="sr-only">{caption}</caption>
        <thead>
          {table.getHeaderGroups().map((group) => (
            <tr key={group.id} className="border-b bg-muted">
              {group.headers.map((header) => (
                <th
                  key={header.id}
                  scope="col"
                  className={cn(
                    'h-12 font-medium text-subtle-foreground',
                    cellClass(header.column.columnDef as Column<T>),
                  )}
                >
                  {render(header.column.columnDef.header, header.getContext())}
                </th>
              ))}
            </tr>
          ))}
        </thead>
        <tbody className="divide-y">
          {table.getRowModel().rows.map((row) => (
            <tr key={row.id} className="relative transition-colors hover:bg-hover">
              {row.getAllCells().map((cell) => (
                <td key={cell.id} className={cn('h-12.75', cellClass(cell.column.columnDef as Column<T>))}>
                  {render(cell.column.columnDef.cell, cell.getContext())}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/**
 * Calls the function of a column. TanStack's own renderer uses it as a component, and columns that
 * are created again would then replace every cell, which loses the focus and clicks on links.
 */
function render<C>(content: ReactNode | ((context: C) => ReactNode), context: C): ReactNode {
  return typeof content === 'function' ? content(context) : content;
}

function cellClass<T extends RowData>({ meta }: Column<T>) {
  return cn('px-2 first:pl-6 last:pr-6 lg:px-3', meta?.align === 'right' && 'text-right', meta?.className);
}

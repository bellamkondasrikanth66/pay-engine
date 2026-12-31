import * as z from '@/lib/zod';

/** An exact amount as text. See parseExactJson. */
export const money = z.string().regex(/^-?\d+\.\d{2}$/);

/** A number with decimal places that is not money, such as a percentage. It can also be a whole number. */
export const decimal = z.union([z.string(), z.number()]).pipe(z.coerce.number());

export const instant = z.iso.datetime({ offset: true });

export const id = z.uuid();

/** Lists have the same form in all services. */
export function pageOf<T extends z.ZodType>(item: T) {
  return z.object({
    content: z.array(item),
    page: z.number(),
    size: z.number(),
    totalElements: z.number(),
    totalPages: z.number(),
  });
}

export type Page<T> = {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
};

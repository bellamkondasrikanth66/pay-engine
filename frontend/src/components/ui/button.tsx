import * as React from 'react';
import { cva, type VariantProps } from 'class-variance-authority';
import { cn } from '@/lib/utils';
import { Slot } from 'radix-ui';

const buttonVariants = cva(
  "focus-ring inline-flex shrink-0 items-center justify-center gap-2 rounded-lg font-semibold whitespace-nowrap transition-colors disabled:pointer-events-none disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
  {
    variants: {
      variant: {
        default: 'bg-primary text-primary-foreground hover:bg-primary-hover active:bg-primary',
        destructive: 'bg-destructive-tint text-destructive-text hover:bg-destructive/15',
        outline: 'border bg-card hover:bg-muted active:bg-card',
        ghost: 'hover:bg-muted active:bg-transparent',
        link: 'text-brand-text underline-offset-4 hover:underline',
      },
      size: {
        default: 'h-10.5 px-4.5',
        sm: 'h-9 px-3 text-sm',
        link: 'h-auto rounded-sm',
        icon: 'size-9',
        'icon-lg': 'size-10.5',
      },
    },
    defaultVariants: { variant: 'default', size: 'default' },
  },
);

function Button({
  className,
  variant = 'default',
  size = 'default',
  asChild = false,
  ...props
}: React.ComponentProps<'button'> &
  VariantProps<typeof buttonVariants> & {
    asChild?: boolean;
  }) {
  const Comp = asChild ? Slot.Root : 'button';

  return (
    <Comp
      // In a form, HTML would make every button submit it. Enter would then press the first one, which
      // is "Cancel". A button that submits has to say so.
      type={asChild ? undefined : 'button'}
      data-slot="button"
      data-variant={variant}
      data-size={size}
      className={cn(buttonVariants({ variant, size, className }))}
      {...props}
    />
  );
}

export { Button, buttonVariants };

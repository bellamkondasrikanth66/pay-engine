import type { ReactNode } from 'react';

type PageHeaderProps = {
  title: ReactNode;
  /** For the tab of the browser, if the heading is not plain text. */
  documentTitle?: string;
  description?: ReactNode;
  children?: ReactNode;
};

export function PageHeader({ title, documentTitle, description, children }: PageHeaderProps) {
  const name = documentTitle ?? (typeof title === 'string' ? title : '');
  return (
    <header className="mb-6 flex flex-wrap items-center justify-between gap-x-6 gap-y-4">
      <title>{name === '' ? 'PayEngine' : `${name} · PayEngine`}</title>
      <div className="min-w-0">
        <h1 className="text-[1.75rem] leading-tight font-bold tracking-[-0.045em] sm:text-[2.125rem]">
          {title}
        </h1>
        {description && <p className="mt-1 max-w-3xl text-muted-foreground">{description}</p>}
      </div>
      {children && <div className="flex flex-wrap items-center gap-3.5 max-sm:w-full">{children}</div>}
    </header>
  );
}

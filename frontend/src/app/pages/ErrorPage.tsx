import { Button } from '@/components/ui/button';

/** Shown if a page itself has a defect, so that the user does not look at an empty screen. */
export function ErrorPage() {
  return (
    <div role="alert" className="flex flex-col items-center px-6 py-24 text-center">
      <title>Something went wrong · PayEngine</title>
      <h1 className="text-xl font-semibold">This page could not be shown</h1>
      <p className="mt-2 max-w-md text-muted-foreground">
        Your payments are not affected. Load the page again, or go back to the overview.
      </p>
      <div className="mt-6 flex gap-3">
        <Button variant="outline" asChild>
          <a href="/">Go to the overview</a>
        </Button>
        <Button onClick={() => window.location.reload()}>Load again</Button>
      </div>
    </div>
  );
}

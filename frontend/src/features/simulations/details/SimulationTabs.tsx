import type { ReactNode } from 'react';
import { useSearchParams } from 'react-router';

import { Button } from '@/components/ui/button';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';

const TABS = [
  { value: 'overview', label: 'Overview' },
  { value: 'details', label: 'Execution Details' },
  { value: 'explanation', label: 'How It Works' },
] as const;

type Tab = (typeof TABS)[number]['value'];

/** The address remembers the tab, next to the run that it shows. Changing it only reads what is there. */
function useTab() {
  const [params, setParams] = useSearchParams();
  const current = TABS.find(({ value }) => value === params.get('tab'))?.value ?? 'overview';

  function open(tab: string) {
    const next = new URLSearchParams(params);
    if (tab === 'overview') {
      next.delete('tab');
    } else {
      next.set('tab', tab);
    }
    setParams(next, { replace: true, preventScrollReset: true });
  }

  return { current, open };
}

export function SimulationTabs({ panels }: { panels: Record<Tab, ReactNode> }) {
  const { current, open } = useTab();

  return (
    <Tabs value={current} onValueChange={open}>
      <TabsList aria-label="Simulation" className="mb-4.5">
        {TABS.map(({ value, label }) => (
          <TabsTrigger key={value} value={value} data-tab={value}>
            {label}
          </TabsTrigger>
        ))}
      </TabsList>
      {TABS.map(({ value }) => (
        <TabsContent key={value} value={value}>
          {panels[value]}
        </TabsContent>
      ))}
    </Tabs>
  );
}

/** Leads from one tab to another. The focus moves with it, because this button disappears. */
export function TabLink({ tab, children }: { tab: Tab; children: string }) {
  const { open } = useTab();
  return (
    <Button
      variant="link"
      size="link"
      onClick={() => {
        open(tab);
        document.querySelector<HTMLElement>(`[data-tab="${tab}"]`)?.focus();
      }}
    >
      {children}
    </Button>
  );
}

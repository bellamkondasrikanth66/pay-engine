import type { ReactNode } from 'react';
import { useSearchParams } from 'react-router';

import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';

const TABS = [
  { value: 'overview', label: 'Overview' },
  { value: 'details', label: 'Execution Details' },
  { value: 'explanation', label: 'How It Works' },
] as const;

type Tab = (typeof TABS)[number]['value'];

/** The address remembers the tab, next to the run that it shows. Changing it only reads what is there. */
export function SimulationTabs({ panels }: { panels: Record<Tab, ReactNode> }) {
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

  return (
    <Tabs value={current} onValueChange={open}>
      <TabsList aria-label="Simulation" className="mb-4.5">
        {TABS.map(({ value, label }) => (
          <TabsTrigger key={value} value={value}>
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

import { Cell, Pie, PieChart } from 'recharts';

import { cn } from '@/lib/utils';

export type DonutSegment = { key: string; label: string; count: number; colour: string };

type DonutChartProps = {
  segments: readonly DonutSegment[];
  total: number;
  /** Below the number in the middle, as in "Payments" */
  unit: string;
  onSelect?: (key: string) => void;
};

const SIZE = 160;

/**
 * Shows shares of a whole. The list next to it has the same numbers as text and, where segments can
 * be chosen, a link for each of them. That is why assistive technology can skip the picture.
 */
export function DonutChart({ segments, total, unit, onSelect }: DonutChartProps) {
  const visible = segments.filter((segment) => segment.count > 0);

  return (
    <div className="relative mx-auto" style={{ width: SIZE, height: SIZE }} aria-hidden="true">
      <PieChart width={SIZE} height={SIZE} accessibilityLayer={false}>
        {visible.length === 0 && (
          <Pie
            data={[{ value: 1 }]}
            dataKey="value"
            innerRadius={63}
            outerRadius={80}
            fill="var(--muted)"
            stroke="none"
            isAnimationActive={false}
          />
        )}
        <Pie
          data={visible}
          dataKey="count"
          nameKey="label"
          innerRadius={63}
          outerRadius={80}
          startAngle={90}
          endAngle={-270}
          minAngle={4}
          stroke="var(--card)"
          strokeWidth={visible.length > 1 ? 1.5 : 0}
          isAnimationActive={false}
          rootTabIndex={-1}
          onClick={(_, index) => {
            const segment = visible[index];
            if (segment) {
              onSelect?.(segment.key);
            }
          }}
        >
          {visible.map((segment) => (
            <Cell
              key={segment.key}
              fill={segment.colour}
              className={cn('outline-none', onSelect && 'cursor-pointer transition-opacity hover:opacity-80')}
            />
          ))}
        </Pie>
      </PieChart>
      <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center">
        <span className="text-[1.75rem] leading-8 font-bold tracking-[-0.03em]">
          {total.toLocaleString('en-US')}
        </span>
        <span className="text-sm text-muted-foreground">{unit}</span>
      </div>
    </div>
  );
}

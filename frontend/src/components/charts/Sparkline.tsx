import { useId } from 'react';

const WIDTH = 62;
const HEIGHT = 20;
const STROKE = 2;

/** A small line without axes. The number beside it says what matters, so screen readers skip it. */
export function Sparkline({ values }: { values: readonly number[] }) {
  const gradient = useId();
  const highest = Math.max(...values);
  const lowest = Math.min(...values, 0);
  const span = highest - lowest || 1;
  const usable = HEIGHT - STROKE;
  const points = values.map((value, index) => {
    const x = (index / Math.max(1, values.length - 1)) * (WIDTH - STROKE) + STROKE / 2;
    const y = usable - ((value - lowest) / span) * usable + STROKE / 2;
    return `${x.toFixed(1)},${y.toFixed(1)}`;
  });

  return (
    <svg width={WIDTH} height={HEIGHT} className="shrink-0" aria-hidden="true" data-testid="sparkline">
      <defs>
        <linearGradient id={gradient} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="var(--chart-1)" stopOpacity={0.22} />
          <stop offset="100%" stopColor="var(--chart-1)" stopOpacity={0} />
        </linearGradient>
      </defs>
      <polygon
        points={`${STROKE / 2},${HEIGHT} ${points.join(' ')} ${WIDTH - STROKE / 2},${HEIGHT}`}
        fill={`url(#${gradient})`}
      />
      <polyline
        points={points.join(' ')}
        fill="none"
        stroke="var(--chart-1)"
        strokeWidth={1.75}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

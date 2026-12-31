const WIDTH = 62;
const HEIGHT = 20;
const STROKE = 2;

/** A small line without axes. The number beside it says what matters, so screen readers skip it. */
export function Sparkline({ values }: { values: readonly number[] }) {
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

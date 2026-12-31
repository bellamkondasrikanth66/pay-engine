import { useId } from 'react';
import {
  Area,
  CartesianGrid,
  ComposedChart,
  Line,
  ReferenceDot,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';

import { useIsNarrow } from '@/hooks/useMediaQuery';

import { chooseTicks, niceAxis } from './ticks';

export type FinancialChartPoint = {
  label: string;
  axisLabel: string;
  /** Without any of these, the ticks are distributed evenly. */
  tick?: 'major' | 'minor';
  current: number | null;
  currentText: string | null;
  previousLabel: string | null;
  previous: number | null;
  previousText: string | null;
};

type FinancialChartProps = {
  /** Describes the chart, as in "Net volume over time" */
  title: string;
  points: FinancialChartPoint[];
  formatAxis: (value: number) => string;
  /** For counts, an axis with 0.5 would make no sense. */
  wholeNumbers?: boolean;
};

const AXIS_WIDTH = 55;

/** Up to this many points with a value get a dot. Between empty ones, they would only be thin spikes. */
const MAX_DOTS = 12;

/** Compares a period with the one before. The colours are variables, so both themes just work. */
export function FinancialChart({ title, points, formatAxis, wholeNumbers = false }: FinancialChartProps) {
  const gradient = useId();
  const narrow = useIsNarrow();
  const data = points.map((point, index) => ({ ...point, index }));
  const axis = niceAxis(
    Math.max(0, ...data.flatMap(({ current, previous }) => [current ?? 0, previous ?? 0])),
    wholeNumbers,
  );
  const last = data.findLast((point) => point.current !== null);
  const withValue = data.filter(({ current }) => current !== null && current !== 0);
  const dots = withValue.length <= MAX_DOTS ? withValue : [];
  const compared = points.some(({ previousText }) => previousText !== null);

  return (
    <figure aria-label={title}>
      <div className="h-62 w-full" data-testid="financial-chart">
        <ResponsiveContainer width="100%" height="100%" initialDimension={{ width: 900, height: 248 }}>
          <ComposedChart data={data} margin={{ top: 12, right: 0, bottom: 0, left: 0 }} title={title}>
            <defs>
              <linearGradient id={gradient} x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor="var(--chart-1)" stopOpacity={0.26} />
                <stop offset="55%" stopColor="var(--chart-1)" stopOpacity={0.09} />
                <stop offset="100%" stopColor="var(--chart-1)" stopOpacity={0} />
              </linearGradient>
            </defs>
            <CartesianGrid vertical={false} stroke="var(--grid)" />
            <XAxis
              dataKey="index"
              type="number"
              domain={[0, Math.max(1, data.length - 1)]}
              ticks={chooseTicks(points, narrow ? 4 : 7)}
              tickFormatter={(index: number) => data[index]?.axisLabel ?? ''}
              padding={{ right: 24 }}
              axisLine={false}
              tickLine={false}
              tickMargin={12}
              height={36}
              interval={0}
              tick={{ fill: 'var(--muted-foreground)', fontSize: 13 }}
            />
            <YAxis
              width={AXIS_WIDTH}
              ticks={axis}
              domain={[0, axis.at(-1) ?? 0]}
              tickFormatter={formatAxis}
              axisLine={false}
              tickLine={false}
              tick={{
                fill: 'var(--muted-foreground)',
                fontSize: 13,
                textAnchor: 'start',
                dx: 8 - AXIS_WIDTH,
              }}
            />
            <Tooltip
              content={<ChartTooltip points={points} />}
              cursor={{ stroke: 'var(--muted-foreground)', strokeOpacity: 0.5 }}
              isAnimationActive={false}
            />
            {compared && (
              <Line
                dataKey="previous"
                type="linear"
                stroke="var(--chart-previous)"
                strokeWidth={1.5}
                strokeDasharray="4 4"
                dot={false}
                activeDot={false}
                isAnimationActive={false}
              />
            )}
            <Area
              dataKey="current"
              type="linear"
              stroke="var(--chart-1)"
              strokeWidth={2.5}
              strokeLinejoin="round"
              fill={`url(#${gradient})`}
              activeDot={{ r: 4.5, fill: 'var(--chart-1)', stroke: 'var(--card)', strokeWidth: 2 }}
              isAnimationActive={false}
            />
            {dots.map(({ index, current }) => (
              <ReferenceDot
                key={index}
                x={index}
                y={current ?? 0}
                r={3.5}
                fill="var(--chart-1)"
                stroke="var(--card)"
                strokeWidth={1.5}
                ifOverflow="visible"
              />
            ))}
            {last && dots.length === 0 && (
              <ReferenceDot
                x={last.index}
                y={last.current ?? 0}
                r={4.5}
                fill="var(--chart-1)"
                stroke="none"
                ifOverflow="visible"
              />
            )}
          </ComposedChart>
        </ResponsiveContainer>
      </div>
      <ChartTable title={title} points={points} compared={compared} />
    </figure>
  );
}

type TooltipProps = { active?: boolean; label?: string | number; points: FinancialChartPoint[] };

function ChartTooltip({ active, label, points }: TooltipProps) {
  const point = points[Number(label)];
  if (!active || !point) {
    return null;
  }
  return (
    <div className="space-y-1 rounded-lg border bg-popover px-3 py-2 text-sm shadow-overlay">
      {point.currentText !== null && (
        <TooltipRow mark="border-primary" value={point.currentText} label={point.label} />
      )}
      {point.previousText !== null && (
        <TooltipRow
          mark="border-(--chart-previous) border-dashed"
          value={point.previousText}
          label={point.previousLabel ?? ''}
        />
      )}
    </div>
  );
}

function TooltipRow({ mark, value, label }: { mark: string; value: string; label: string }) {
  return (
    <p className="flex items-center gap-2 whitespace-nowrap">
      <span className={`w-3.5 border-t-2 ${mark}`} aria-hidden="true" />
      <span className="font-semibold tabular-nums">{value}</span>
      <span className="text-muted-foreground">{label}</span>
    </p>
  );
}

/** The same numbers for everybody who cannot use the picture. */
function ChartTable({
  title,
  points,
  compared,
}: {
  title: string;
  points: FinancialChartPoint[];
  compared: boolean;
}) {
  return (
    <div className="sr-only">
      <table>
        <caption>{compared ? `${title}, compared with the previous period` : title}</caption>
        <thead>
          <tr>
            <th scope="col">Time</th>
            <th scope="col">Value</th>
            {compared && (
              <>
                <th scope="col">Time in the previous period</th>
                <th scope="col">Value in the previous period</th>
              </>
            )}
          </tr>
        </thead>
        <tbody>
          {points.map((point, index) => (
            <tr key={index}>
              <th scope="row">{point.label}</th>
              <td>{point.currentText ?? 'Not yet'}</td>
              {compared && (
                <>
                  <td>{point.previousLabel ?? 'None'}</td>
                  <td>{point.previousText ?? 'None'}</td>
                </>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

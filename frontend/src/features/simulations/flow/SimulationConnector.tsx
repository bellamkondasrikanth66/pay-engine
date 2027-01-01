import { m } from 'motion/react';

import { cn } from '@/lib/utils';

import type { Line } from './geometry';
import type { FlowLink, LinkState } from './model';
import { TONES } from './tones';

type SimulationConnectorProps = {
  link: FlowLink;
  state: LinkState | undefined;
  line: Line;
  /** Something has just happened on this way, so the line is drawn once more. */
  current: boolean;
  still: boolean;
};

/** The line between two nodes, with an arrow at its end. */
export function SimulationConnector({ link, state, line, current, still }: SimulationConnectorProps) {
  const tone = state?.tone ?? 'idle';
  const { path, end, middle } = line;
  const interrupted = link.dashed && tone === 'rejected';
  return (
    <g
      data-link={`${link.from}>${link.to}`}
      data-tone={tone}
      className={cn('transition-colors duration-300', TONES[tone].line)}
      fill="none"
      stroke="currentColor"
      strokeWidth={tone === 'idle' ? 1.25 : 1.75}
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path d={path} strokeDasharray={link.dashed ? '3 5' : undefined} />
      <path
        d="M -5 -4 L 0 0 L -5 4"
        transform={`translate(${end.x} ${end.y}) rotate(${(end.angle * 180) / Math.PI})`}
      />
      {current && !still && !link.dashed && (
        <m.path
          d={path}
          className="text-primary"
          strokeWidth={2.5}
          initial={{ pathLength: 0 }}
          animate={{ pathLength: 1 }}
          transition={{ duration: 0.6, ease: 'easeInOut' }}
        />
      )}
      {interrupted && (
        <g transform={`translate(${middle.x} ${middle.y})`}>
          <circle r={9} className="fill-card" />
          <path d="M -3.5 -3.5 L 3.5 3.5 M 3.5 -3.5 L -3.5 3.5" strokeWidth={2} />
        </g>
      )}
    </g>
  );
}

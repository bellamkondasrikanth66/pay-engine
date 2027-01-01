import { useMemo } from 'react';

import { useMediaQuery } from '@/hooks/useMediaQuery';
import { useWidth } from '@/hooks/useWidth';
import { cn } from '@/lib/utils';

import { arrange } from './geometry';
import { type Flow, type Frame, linkId } from './model';
import { SimulationConnector } from './SimulationConnector';
import { SimulationNode } from './SimulationNode';
import { TONES } from './tones';

type FlowDiagramProps = {
  flow: Flow;
  frame: Pick<Frame, 'nodes' | 'links' | 'changed'> | undefined;
  /** Read out instead of the picture */
  label: string;
  /** Points out what the frame has changed. */
  emphasize: boolean;
};

/** A diagram of one moment. It is drawn for the space it has: from left to right, or from top to bottom. */
export function FlowDiagram({ flow, frame, label, emphasize }: FlowDiagramProps) {
  const { ref, width } = useWidth<HTMLDivElement>(960);
  const still = useMediaQuery('(prefers-reduced-motion: reduce)');
  const layout = useMemo(() => arrange(flow, width), [flow, width]);
  const isCurrent = (id: string) => emphasize && frame !== undefined && frame.changed.has(id);
  const labelAt = (node: string) =>
    flow.links
      .filter(({ from }) => from === node)
      .map((link) => frame?.links[linkId(link)])
      .find((state) => state?.label);
  return (
    <div ref={ref} role="img" aria-label={label} className="relative" style={{ height: layout.height }}>
      {layout.lanes.map(({ label: name, top, height }) => (
        <div
          key={name}
          className="absolute inset-x-0 rounded-lg border border-dashed"
          style={{ top, height }}
        >
          <span className="absolute -top-2 left-3 bg-card px-1.5 text-xs leading-4 font-medium text-muted-foreground">
            {name}
          </span>
        </div>
      ))}
      <svg className="absolute inset-0" width={width} height={layout.height} aria-hidden="true">
        {flow.links.map((link) => {
          const line = layout.lineOf(link);
          const id = linkId(link);
          return (
            line && (
              <SimulationConnector
                key={id}
                link={link}
                line={line}
                state={frame?.links[id]}
                current={isCurrent(id)}
                still={still}
              />
            )
          );
        })}
      </svg>
      {flow.nodes.map((node) => {
        const box = layout.boxes[node.id];
        return (
          box && (
            <SimulationNode
              key={node.id}
              node={node}
              box={box}
              state={frame?.nodes[node.id]}
              narrow={layout.narrow}
              current={isCurrent(node.id)}
              remark={layout.narrow ? labelAt(node.id) : undefined}
            />
          )
        );
      })}
      {!layout.narrow &&
        flow.links.map((link) => {
          const state = frame?.links[linkId(link)];
          const line = state?.label ? layout.lineOf(link) : null;
          return line && state ? (
            <span
              key={linkId(link)}
              className={cn(
                'absolute -translate-x-1/2 bg-card px-1.5 text-[0.8125rem] leading-4 font-medium whitespace-nowrap',
                TONES[state.tone].note,
              )}
              style={{ left: line.middle.x, top: line.middle.y + 12 }}
            >
              {state.label}
            </span>
          ) : null;
        })}
    </div>
  );
}

import { cn } from '@/lib/utils';

import { type Box, TILE } from './geometry';
import type { FlowNode, LinkState, NodeState } from './model';
import { TONES } from './tones';

type SimulationNodeProps = {
  node: FlowNode;
  state: NodeState | undefined;
  box: Box;
  narrow: boolean;
  /** Something has just happened here. */
  current: boolean;
  /** On a narrow screen, there is no room for a text next to a line. So the node where it begins shows it. */
  remark?: LinkState;
};

const CURRENT = 'border-primary ring-3 ring-primary/20';

export function SimulationNode({ node, state, box, narrow, current, remark }: SimulationNodeProps) {
  const { tone, note } = state ?? { tone: 'idle' as const, note: '' };
  const { icon: Icon } = node;
  const { icon: Badge, label: status, tile, badge, note: noteColour } = TONES[tone];
  const symbol = Badge && (
    <span
      className={cn(
        'flex shrink-0 items-center justify-center rounded-full',
        badge,
        node.small ? 'size-4' : 'absolute -right-1.5 -bottom-1.5 size-4.5 ring-2 ring-card',
      )}
    >
      <Badge className="size-2.5" strokeWidth={3} aria-hidden="true" />
    </span>
  );

  if (node.small) {
    const tight = box.halfWidth < 45;
    return (
      <div
        data-node={node.id}
        data-tone={tone}
        className={cn(
          'absolute flex items-center rounded-lg border text-sm transition-colors duration-300',
          tight ? 'justify-center gap-1' : box.halfWidth < 70 ? 'gap-1 px-1.5 text-xs' : 'gap-2 px-2.5',
          tile,
          current && CURRENT,
        )}
        style={{
          left: box.x - box.halfWidth,
          top: box.y - box.halfHeight,
          width: box.halfWidth * 2,
          height: box.halfHeight * 2,
        }}
      >
        {box.halfWidth > 82 && <Icon className="size-3.5 shrink-0" aria-hidden="true" />}
        <span className={cn('whitespace-nowrap tabular-nums', note ? 'font-semibold' : 'flex-1 font-medium')}>
          {node.label}
        </span>
        {note && <span className={tight ? 'sr-only' : 'min-w-0 flex-1 truncate'}>{note}</span>}
        {symbol}
      </div>
    );
  }
  return (
    <div
      data-node={node.id}
      data-tone={tone}
      className={cn('absolute flex', narrow ? 'items-center gap-3.5' : 'flex-col items-center')}
      style={
        narrow
          ? { left: box.x - TILE / 2, top: box.y - 38, height: 76 }
          : { left: box.x - box.textWidth / 2, top: box.y - TILE / 2, width: box.textWidth }
      }
    >
      <span
        className={cn(
          'relative flex shrink-0 items-center justify-center rounded-xl border transition-colors duration-300',
          tile,
          node.conceptual && 'border-dashed border-muted-foreground/60',
          current && CURRENT,
        )}
        style={{ width: TILE, height: TILE }}
      >
        <Icon className="size-5" strokeWidth={1.75} aria-hidden="true" />
        {symbol}
      </span>
      {/* Covers the lines behind it, so that they never cross the text. */}
      <span
        className={cn('bg-card', narrow ? 'min-w-0' : 'mt-1 px-1 pt-0.5 text-center')}
        style={narrow ? { maxWidth: box.textWidth } : undefined}
      >
        <span className="block text-sm leading-4.5 font-medium">{node.label}</span>
        {note && (
          <span className={cn('block text-[0.8125rem] leading-4', noteColour)}>
            {status && <span className="sr-only">{status}: </span>}
            {note}
          </span>
        )}
        {remark && (
          <span className={cn('block text-[0.8125rem] leading-4', TONES[remark.tone].note)}>
            {remark.label}
          </span>
        )}
      </span>
    </div>
  );
}

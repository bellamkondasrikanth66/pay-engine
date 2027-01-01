import type { Flow, FlowLink, FlowNode } from './model';

/** Below this width, a diagram runs from top to bottom. */
const NARROW = 620;

export const TILE = 44;

/** Room for the text below a tile. In a narrow column, the name or the note needs two lines. */
const TEXT_HEIGHT = { oneLine: 46, twoLines: 66 };

const ONE_LINE = 190;

const SMALL_HEIGHT = 32;

const ROW = { wide: 128, narrow: 82 };

const PADDING = { wide: 12, narrow: 10 };

/** The side on which lines go around other nodes on a narrow screen. */
const DETOUR = 15;

const GAP = 7;

export type Box = {
  x: number;
  y: number;
  halfWidth: number;
  halfHeight: number;
  /** Of the text below it */
  textHeight: number;
  /** For the text next to it */
  textWidth: number;
};

export type Line = {
  path: string;
  /** The tip of the arrow and where it points to */
  end: { x: number; y: number; angle: number };
  middle: { x: number; y: number };
};

export type Lane = { label: string; top: number; height: number };

export type Layout = {
  narrow: boolean;
  height: number;
  boxes: Record<string, Box>;
  lanes: Lane[];
  lineOf: (link: FlowLink) => Line | null;
};

/** Calculates where everything is, in pixels. So text is never scaled, and lines always meet their nodes. */
export function arrange(flow: Flow, width: number): Layout {
  const narrow = width < NARROW;
  const detours = Math.max(0, ...flow.links.map(({ detour = 0 }) => detour));
  const gutter = narrow ? detours * DETOUR : 0;
  const pitch = narrow ? ROW.narrow : ROW.wide;
  const padding = narrow ? PADDING.narrow : PADDING.wide;
  const laneSpace = flow.lanes ? 30 : 0;
  const rows = flow.nodes.map((node) => (narrow ? node.narrow : node.wide)[1]);
  const first = Math.min(...rows);
  const top = padding + laneSpace + (flow.nodes.every(({ small }) => small) ? SMALL_HEIGHT : TILE) / 2;

  // Small boxes contain their text, so their column does not become as narrow as the others.
  const even = width / flow.columns.wide;
  const firstColumn = flow.nodes.some(({ small }) => small) ? Math.max(even, 176) : even;
  const otherColumns = (width - firstColumn) / (flow.columns.wide - 1);
  const center = (column: number) => firstColumn + (column - 0.5) * otherColumns;

  const place = (node: FlowNode): Box => {
    const [column, row] = narrow ? node.narrow : node.wide;
    const columnWidth = narrow ? width / flow.columns.narrow : node.small ? firstColumn : otherColumns;
    const y = top + (row - first) * pitch;
    if (node.small) {
      const halfWidth = Math.min(columnWidth - (narrow ? 8 : 20), 190) / 2;
      const x = narrow ? (column + 0.5) * columnWidth : Math.max(halfWidth, (column + 0.5) * columnWidth);
      return { x, y, halfWidth, halfHeight: SMALL_HEIGHT / 2, textHeight: 0, textWidth: 0 };
    }
    const half = TILE / 2;
    return narrow
      ? {
          x: gutter + half,
          y,
          halfWidth: half,
          halfHeight: half,
          textHeight: 0,
          textWidth: width - gutter - TILE - 14,
        }
      : {
          x: column === 0 ? firstColumn / 2 : center(column),
          y,
          halfWidth: half,
          halfHeight: half,
          textHeight: columnWidth < ONE_LINE ? TEXT_HEIGHT.twoLines : TEXT_HEIGHT.oneLine,
          textWidth: columnWidth - 10,
        };
  };
  const boxes = Object.fromEntries(flow.nodes.map((node) => [node.id, place(node)]));
  const bottomOf = (id: string) => {
    const box = boxes[id];
    return box ? box.y + box.halfHeight + box.textHeight : 0;
  };
  const height = Math.max(...flow.nodes.map(({ id }) => bottomOf(id))) + padding;

  const lanes = (flow.lanes ?? []).map(({ label, nodes }) => {
    const start =
      Math.min(...nodes.map((id) => (boxes[id]?.y ?? 0) - (boxes[id]?.halfHeight ?? 0))) - laneSpace;
    return { label, top: start, height: Math.max(...nodes.map(bottomOf)) + 4 - start };
  });

  const lineOf = (link: FlowLink): Line | null => {
    const [from, to] = [boxes[link.from], boxes[link.to]];
    if (!from || !to) {
      return null;
    }
    if (narrow) {
      return link.detour ? around(from, to, link.detour) : down(from, to);
    }
    return Math.abs(from.x - to.x) < 1 ? vertical(from, to) : across(from, to, link.bend ?? 0);
  };
  return { narrow, height: height + (flow.lanes ? 4 : 0), boxes, lanes, lineOf };
}

/** From one column to another. */
function across(from: Box, to: Box, bend: number): Line {
  const direction = to.x > from.x ? 1 : -1;
  const shift = Math.sign(bend) * 9;
  const start = { x: from.x + direction * (from.halfWidth + GAP), y: from.y + shift };
  const end = { x: to.x - direction * (to.halfWidth + GAP), y: to.y + shift };
  const middle = { x: (start.x + end.x) / 2, y: (start.y + end.y) / 2 + bend * 0.75 };
  const path = `M ${start.x} ${start.y} C ${middle.x} ${start.y + bend}, ${middle.x} ${end.y + bend}, ${end.x} ${end.y}`;
  // A strongly curved line arrives at an angle.
  const angle = Math.atan2(-bend, Math.abs(end.x - middle.x));
  return { path, end: { ...end, angle: direction > 0 ? angle : Math.PI - angle }, middle };
}

/** Between two rows of a wide diagram. A line that leads down begins below the text of its node. */
function vertical(from: Box, to: Box): Line {
  const downwards = to.y > from.y;
  const start = downwards ? from.y + from.halfHeight + from.textHeight : from.y - from.halfHeight - GAP;
  const end = downwards ? to.y - to.halfHeight - GAP : to.y + to.halfHeight + to.textHeight;
  return {
    path: `M ${from.x} ${start} L ${to.x} ${end}`,
    end: { x: to.x, y: end, angle: downwards ? Math.PI / 2 : -Math.PI / 2 },
    middle: { x: from.x, y: (start + end) / 2 },
  };
}

/** From one row to the next on a narrow screen. */
function down(from: Box, to: Box): Line {
  const direction = to.y > from.y ? 1 : -1;
  const start = from.y + direction * (from.halfHeight + GAP / 2);
  const end = to.y - direction * (to.halfHeight + GAP);
  const middle = { x: (from.x + to.x) / 2, y: (start + end) / 2 };
  return {
    path: `M ${from.x} ${start} C ${from.x} ${middle.y}, ${to.x} ${middle.y}, ${to.x} ${end}`,
    end: { x: to.x, y: end, angle: (direction * Math.PI) / 2 },
    middle,
  };
}

/** Past other nodes, at the left edge of a narrow screen. */
function around(from: Box, to: Box, level: number): Line {
  const direction = to.y > from.y ? 1 : -1;
  const edge = from.x - from.halfWidth - level * DETOUR + 3;
  const start = { x: from.x - from.halfWidth - 3, y: from.y + direction * 8 };
  const end = { x: to.x - to.halfWidth - GAP, y: to.y - direction * 8 };
  const radius = Math.min(10, start.x - edge);
  return {
    path: [
      `M ${start.x} ${start.y}`,
      `L ${edge + radius} ${start.y}`,
      `Q ${edge} ${start.y} ${edge} ${start.y + direction * radius}`,
      `L ${edge} ${end.y - direction * radius}`,
      `Q ${edge} ${end.y} ${edge + radius} ${end.y}`,
      `L ${end.x} ${end.y}`,
    ].join(' '),
    end: { ...end, angle: 0 },
    middle: { x: edge, y: (start.y + end.y) / 2 },
  };
}

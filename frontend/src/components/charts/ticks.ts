/** Evenly distributed positions that always include the first and the last one. */
export function pickTicks(length: number, wanted: number): number[] {
  if (length <= wanted) {
    return Array.from({ length }, (_, index) => index);
  }
  return Array.from({ length: wanted }, (_, index) => Math.round((index * (length - 1)) / (wanted - 1)));
}

/** All marked positions if there is room for them, or else the major ones. */
export function chooseTicks(points: readonly { tick?: 'major' | 'minor' }[], wanted: number): number[] {
  const marked = points.flatMap(({ tick }, index) => (tick ? [{ tick, index }] : []));
  if (marked.length === 0) {
    return pickTicks(points.length, wanted);
  }
  const chosen = marked.length <= wanted ? marked : marked.filter(({ tick }) => tick === 'major');
  return pickTicks(chosen.length, wanted).flatMap((position) => chosen[position]?.index ?? []);
}

const STEPS = [1, 2, 2.5, 5, 10];

/** Four equal steps from zero to a round number that is not below the highest value. */
export function niceAxis(highest: number, wholeNumbers = false): number[] {
  const least = Math.max(highest / 4, wholeNumbers ? 1 : 0.01);
  const magnitude = 10 ** Math.floor(Math.log10(least));
  const steps = STEPS.map((step) => step * magnitude);
  const step =
    steps.find((candidate) => candidate >= least && (!wholeNumbers || Number.isInteger(candidate))) ??
    10 * magnitude;
  return [0, 1, 2, 3, 4].map((index) => index * step);
}

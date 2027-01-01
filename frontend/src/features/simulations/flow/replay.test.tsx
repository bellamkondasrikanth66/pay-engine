import { act, fireEvent, renderHook, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { FakeGateway } from '@/test/gateway/fakeGateway';
import { setMediaQueries } from '@/test/media';
import { renderApp } from '@/test/render';

import { MOMENT_MS, useReplay } from './useReplay';

/** Opens a finished run. Only then does the clock stand still, because loading needs it. */
async function openRun(scenario = 'duplicate-payment', status = 'PASSED') {
  const gateway = new FakeGateway();
  const run = gateway.simulations.add(scenario, status);
  const view = renderApp(`/simulations/${scenario}?run=${run.id}`, gateway);
  const card = await screen.findByRole('region', { name: 'Transaction flow' });
  vi.useFakeTimers();
  return { ...view, card, run };
}

const controls = () => within(screen.getByRole('group', { name: 'Visual replay' }));
const press = (name: string) => fireEvent.click(controls().getByRole('button', { name }));
const wait = (milliseconds: number) => act(() => vi.advanceTimersByTime(milliseconds));
/** Each timer begins after the page has shown the moment before it. */
const waitFor = (moments: number) => {
  for (let moment = 0; moment < moments; moment++) {
    wait(MOMENT_MS);
  }
};
const isAt = (text: string) => expect(controls().getByText(text, { ignore: '[role=status]' })).toBeVisible();
const toneOf = (node: string) => document.querySelector(`[data-node="${node}"]`)?.getAttribute('data-tone');

beforeEach(() => vi.useRealTimers());
afterEach(() => vi.useRealTimers());

describe('the visual replay', () => {
  it('shows the result until somebody plays it', async () => {
    const { card } = await openRun();
    waitFor(5);
    expect(toneOf('ledger')).toBe('done');
    expect(controls().getByText(/^\d+ steps$/)).toBeVisible();
    expect(card).toHaveTextContent('A replay sends no payment. The run itself took 0.8 s.');
  });

  it('goes through the recorded moments and ends with the result', async () => {
    const { card } = await openRun();
    const steps = within(card).getByRole('list', { name: 'Steps of the diagram' }).children.length;
    press('Play');
    isAt(`Step 1 of ${steps}`);
    expect(toneOf('ledger')).toBe('idle');
    for (let step = 2; step <= steps; step++) {
      wait(MOMENT_MS);
      isAt(`Step ${step} of ${steps}`);
    }
    expect(toneOf('ledger')).toBe('done');
    expect(controls().getByRole('button', { name: 'Play' })).toBeVisible();
    waitFor(5);
    isAt(`Step ${steps} of ${steps}`);
    press('Play');
    isAt(`Step 1 of ${steps}`);
  });

  it('can be paused, continued and restarted', async () => {
    await openRun();
    press('Play');
    waitFor(2);
    press('Pause');
    waitFor(5);
    isAt('Step 3 of 8');
    press('Play');
    isAt('Step 3 of 8');
    wait(MOMENT_MS);
    isAt('Step 4 of 8');
    press('Restart replay');
    isAt('Step 1 of 8');
    wait(MOMENT_MS);
    isAt('Step 2 of 8');
  });

  it.each([
    ['0.5x', 2],
    ['1x', 1],
    ['2x', 0.5],
  ])('changes only the time between the moments at %s', async (speed, factor) => {
    const { card } = await openRun();
    fireEvent.click(controls().getByRole('radio', { name: speed }));
    press('Play');
    wait(MOMENT_MS * factor - 1);
    isAt('Step 1 of 8');
    wait(1);
    isAt('Step 2 of 8');
    expect(card).toHaveTextContent('The run itself took 0.8 s.');
  });

  it('can be followed step by step, which is read out', async () => {
    await openRun();
    const announcement = controls().getByRole('status');
    press('Next step');
    expect(announcement).toHaveTextContent(/^Step 1 of 8\. .+/);
    press('Next step');
    press('Previous step');
    isAt('Step 1 of 8');
    press('Previous step');
    isAt('Step 1 of 8');
    press('Play');
    expect(announcement).toBeEmptyDOMElement();
    press('Next step');
    waitFor(5);
    isAt('Step 2 of 8');
  });

  it('shows the time that was recorded for each moment', async () => {
    const { card, run } = await openRun();
    const recorded = run.steps.map(
      ({ occurredAt, source }) => `+${Date.parse(occurredAt) - Date.parse(run.createdAt)} ms · ${source}`,
    );
    for (let step = 1; step < 8; step++) {
      press('Next step');
      expect(recorded).toContain(within(card).getByText(/^\+\d+ ms · /).textContent);
    }
  });

  it('requests and sends nothing', async () => {
    const { gateway, router } = await openRun();
    const address = router.state.location;
    const received = gateway.requests.length;
    const used = gateway.simulations.usedRuns;
    for (const action of ['Play', 'Pause', 'Restart replay', 'Next step', 'Play']) {
      press(action);
      waitFor(3);
    }
    waitFor(20);
    expect(gateway.requests).toHaveLength(received);
    expect(gateway.simulations.usedRuns).toBe(used);
    expect(router.state.location).toBe(address);
  });

  it('leaves no timer behind', () => {
    vi.useFakeTimers();
    const { result, unmount } = renderHook(() => useReplay(8));
    act(() => result.current.play());
    expect(vi.getTimerCount()).toBe(1);
    unmount();
    expect(vi.getTimerCount()).toBe(0);
  });

  it('does not move anything if motion is not wanted', async () => {
    setMediaQueries({ 'prefers-reduced-motion': true });
    const { card } = await openRun();
    press('Next step');
    press('Next step');
    isAt('Step 2 of 8');
    expect(card.querySelector('path[pathLength]')).toBeNull();
  });

  it('replays a mistake as it happened', async () => {
    await openRun('duplicate-payment', 'FAILED');
    press('Play');
    waitFor(30);
    expect(toneOf('ledger')).toBe('rejected');
  });

  it('is not offered while a run is going on', async () => {
    const { card } = await openRun('lost-response', 'PENDING_RECOVERY');
    expect(card).toHaveTextContent('Live, as the services report it');
    expect(screen.queryByRole('group', { name: /replay/ })).toBeNull();
  });

  it('has another name for a recording', async () => {
    renderApp('/simulations/lost-response?view=recording');
    expect(await screen.findByRole('group', { name: 'Visual replay of the recording' })).toBeVisible();
  });
});

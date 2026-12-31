/** What a tab tells the others. The session is the same for all of them, because they share the cookie. */
export type TabMessage = 'changed' | 'ended';

const CHANNEL = 'payengine.session';

/** Without a cookie or a token, so that there is nothing to learn from it. */
export function tellOtherTabs(message: TabMessage) {
  const channel = new BroadcastChannel(CHANNEL);
  channel.postMessage(message);
  channel.close();
}

export function onTabMessage(listener: (message: TabMessage) => void): () => void {
  const channel = new BroadcastChannel(CHANNEL);
  channel.onmessage = ({ data }: MessageEvent<TabMessage>) => listener(data);
  return () => channel.close();
}

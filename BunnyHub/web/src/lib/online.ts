/**
 * Whether the site really can't be reached. Browsers can say "offline" while the site works (a VPN, a virtual network
 * card, a local address), so that is checked with one small request before anything is blocked.
 */
const CHECK_MS = 4_000;
const AGAIN_MS = 10_000;

let down = false;
let started = false;
let timer: ReturnType<typeof setTimeout> | undefined;
const heard = new Set<() => void>();

export function nextState(saysOnline: boolean, answered: boolean): boolean {
  return !saysOnline && !answered;
}

async function answers(): Promise<boolean> {
  try {
    return (await fetch("/healthz", { cache: "no-store", redirect: "error", signal: AbortSignal.timeout(CHECK_MS) })).ok;
  } catch {
    return false;
  }
}

async function look() {
  clearTimeout(timer);
  const says = navigator.onLine;
  const now = nextState(says, says || (await answers()));
  // Back online while the request was running: that event already decided.
  if (navigator.onLine !== says) return;
  if (!says) timer = setTimeout(look, AGAIN_MS);
  if (now === down) return;
  down = now;
  heard.forEach((f) => f());
}

export function watchOnline(changed: () => void): () => void {
  heard.add(changed);
  if (!started) {
    started = true;
    window.addEventListener("online", look);
    window.addEventListener("offline", look);
    void look();
  }
  return () => {
    heard.delete(changed);
  };
}

export const isOffline = (): boolean => down;

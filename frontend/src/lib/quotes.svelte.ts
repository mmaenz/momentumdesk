import { api } from './api';
import type { Snapshot } from './types';

/**
 * Live quotes polled from the selected broker's market (GET /api/market/quote). One poll per broker + symbol,
 * shared by every component watching it (chart, tape); paused while the tab is hidden.
 */
type Handler = (q: Snapshot) => void;

interface Poll {
	handlers: Set<Handler>;
	timer: ReturnType<typeof setTimeout> | null;
	busy: boolean;
	failing: boolean;
}

/** IBKR snapshots (Alpaca charts also get every trade from the stream); IBKR allows ~10 requests/s */
const INTERVAL_MS = 1000;
/** after a failure (e.g. IBKR not logged in yet): ask less often until it works again */
const RETRY_MS = 15000;
const polls = new Map<string, Poll>();

function tick(key: string, symbol: string, broker: number) {
	const p = polls.get(key);
	if (!p) return;
	p.timer = null;
	const again = () => {
		if (polls.get(key) === p) p.timer = setTimeout(() => tick(key, symbol, broker), p.failing ? RETRY_MS : INTERVAL_MS);
	};
	if (typeof document !== 'undefined' && document.hidden) return again();
	p.busy = true;
	api
		.get<Snapshot>(`/api/market/quote/${symbol}?broker=${broker}`)
		.then((q) => {
			p.failing = false;
			if (polls.get(key) === p && q.lastPrice > 0) p.handlers.forEach((h) => h(q));
		})
		.catch(() => (p.failing = true))
		.finally(() => {
			p.busy = false;
			again();
		});
}

export function watchQuote(symbol: string, broker: number, handler: Handler): () => void {
	const key = `${broker}:${symbol}`;
	let p = polls.get(key);
	if (!p) {
		p = { handlers: new Set(), timer: null, busy: false, failing: false };
		polls.set(key, p);
		p.timer = setTimeout(() => tick(key, symbol, broker), INTERVAL_MS);
	}
	p.handlers.add(handler);
	const poll = p;
	return () => {
		poll.handlers.delete(handler);
		if (poll.handlers.size === 0 && polls.get(key) === poll) {
			if (poll.timer) clearTimeout(poll.timer);
			polls.delete(key);
		}
	};
}

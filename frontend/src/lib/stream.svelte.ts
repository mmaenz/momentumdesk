import { untrack } from 'svelte';
/**
 * Live updates over a plain WebSocket at /ws (see backend realtime/HubSocket).
 * Client → server: {"type":"auth","token"}, {"type":"subscribe","dest"}, {"type":"unsubscribe","dest"}
 * Server → client: {"dest": "...", "body": {...}}
 */
type Handler = (body: any) => void;

export const streamState = $state({ connected: false });

let socket: WebSocket | null = null;
let token: string | null = null;
let retry: ReturnType<typeof setTimeout> | null = null;
let backoff = 1000;
const handlers = new Map<string, Set<Handler>>();

function send(msg: object) {
	if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(msg));
}

function open() {
	if (!token) return;
	const proto = location.protocol === 'https:' ? 'wss' : 'ws';
	const ws = new WebSocket(`${proto}://${location.host}/ws`);
	socket = ws;
	ws.onopen = () => send({ type: 'auth', token });
	ws.onmessage = (ev) => {
		let msg: { dest: string; body: any };
		try {
			msg = JSON.parse(ev.data);
		} catch {
			return;
		}
		if (msg.dest === '/system') {
			if (msg.body?.type === 'authenticated') {
				streamState.connected = true;
				backoff = 1000;
				for (const dest of handlers.keys()) send({ type: 'subscribe', dest });
			}
			return;
		}
		handlers.get(msg.dest)?.forEach((h) => h(msg.body));
	};
	ws.onclose = () => {
		streamState.connected = false;
		if (socket === ws) socket = null;
		if (token) {
			retry = setTimeout(open, backoff);
			backoff = Math.min(backoff * 2, 15000);
		}
	};
}

export function connectStream(t: string) {
	if (token === t && socket) return;
	disconnectStream();
	token = t;
	open();
}

export function disconnectStream() {
	token = null;
	if (retry) clearTimeout(retry);
	retry = null;
	socket?.close();
	socket = null;
	streamState.connected = false;
}

/** Subscribes to a destination; returns an unsubscribe function. */
export function subscribe(dest: string, handler: Handler): () => void {
	if (!handlers.has(dest)) {
		handlers.set(dest, new Set());
		// untracked: callers subscribe inside $effect, which must not re-run when the connection state changes
		if (untrack(() => streamState.connected)) send({ type: 'subscribe', dest });
	}
	handlers.get(dest)!.add(handler);
	return () => {
		const set = handlers.get(dest);
		set?.delete(handler);
		if (set && set.size === 0) {
			handlers.delete(dest);
			if (untrack(() => streamState.connected)) send({ type: 'unsubscribe', dest });
		}
	};
}

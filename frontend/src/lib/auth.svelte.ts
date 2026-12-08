import type { User } from './types';

const KEY = 'md.session';

function load(): { token: string | null; user: User | null } {
	try {
		const raw = localStorage.getItem(KEY);
		if (raw) return JSON.parse(raw);
	} catch {
		/* storage unavailable */
	}
	return { token: null, user: null };
}

export const auth = $state(load());

export function setSession(token: string, user: User) {
	auth.token = token;
	auth.user = user;
	try {
		localStorage.setItem(KEY, JSON.stringify({ token, user }));
	} catch {
		/* ignore */
	}
}

export function updateUser(user: User) {
	if (auth.token) setSession(auth.token, user);
}

/**
 * Signs out. The server is told first (it locks the broker keys and stops the user's IBKR gateway); keepalive lets
 * the request finish even when the page is being left.
 */
export function logout() {
	if (auth.token) {
		fetch('/api/auth/logout', { method: 'POST', headers: { Authorization: `Bearer ${auth.token}` }, keepalive: true }).catch(() => {});
	}
	auth.token = null;
	auth.user = null;
	try {
		localStorage.removeItem(KEY);
	} catch {
		/* ignore */
	}
}

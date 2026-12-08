import { api } from './api';
import { updateUser } from './auth.svelte';
import type { BrokerAccount, Settings, User } from './types';

function stored(key: string): string | null {
	try {
		return localStorage.getItem(key);
	} catch {
		return null;
	}
}

function store(key: string, value: string | null) {
	try {
		if (value == null) localStorage.removeItem(key);
		else localStorage.setItem(key, value);
	} catch {
		/* ignore */
	}
}

/** Profile data shared by all pages, loaded once after login. */
export const session = $state({
	settings: null as Settings | null,
	/** oldest first (the API orders by id), so brokers[0] is the first one added */
	brokers: [] as BrokerAccount[],
	/** chosen in the dashboard's broker toggle; market data, charts and orders use this account */
	brokerId: (Number(stored('md.broker')) || null) as number | null,
	selectedSymbol: stored('md.symbol') ?? ''
});

/** Wraps a startup request to report its progress (the startup screen lists each one). */
export type Track = <T>(step: 'profile' | 'brokers', p: Promise<T>) => Promise<T>;

export async function loadSession(track: Track = (_, p) => p) {
	const [profile, brokers] = await Promise.all([
		track('profile', api.get<{ user: User; settings: Settings }>('/api/profile')),
		track('brokers', api.get<BrokerAccount[]>('/api/brokers'))
	]);
	session.settings = profile.settings;
	updateUser(profile.user);
	session.brokers = brokers;
	// a removed account (or none chosen yet) falls back to the first broker added
	if (!brokers.some((b) => b.id === session.brokerId)) selectBroker(brokers[0]?.id ?? null);
	return profile.user;
}

/** The globally selected broker account, or undefined when none is connected. */
export function activeBroker(): BrokerAccount | undefined {
	return session.brokers.find((b) => b.id === session.brokerId);
}

export function selectBroker(id: number | null) {
	session.brokerId = id;
	store('md.broker', id == null ? null : String(id));
}

export function selectSymbol(sym: string) {
	session.selectedSymbol = sym.toUpperCase();
	store('md.symbol', session.selectedSymbol);
}

import { api } from './api';

/**
 * Display currency. All data in the app stays in USD (as quoted by the exchange and reported by brokers); amounts
 * are converted only when shown, and user input is converted back to USD once, at the input.
 * Live values use the latest ECB euro reference rate; journal and tax figures use the rate of each trade's date
 * (converted on the server).
 */
export const fx = $state({
	currency: 'USD' as 'USD' | 'EUR',
	/** USD per 1 EUR (ECB) */
	usdPerEur: 1,
	rateDate: null as string | null,
	error: '' as string
});

let timer: ReturnType<typeof setInterval> | null = null;

export async function loadFx(wanted?: string) {
	try {
		const r = await api.get<{ currency: 'USD' | 'EUR'; usdPerEur: number; rateDate: string }>('/api/fx');
		fx.usdPerEur = Number(r.usdPerEur);
		fx.rateDate = r.rateDate;
		fx.currency = (wanted as 'USD' | 'EUR') ?? r.currency;
		fx.error = '';
	} catch (e) {
		// without a rate, show USD rather than wrong numbers
		fx.currency = 'USD';
		fx.error = 'ECB exchange rate unavailable: amounts are shown in USD';
	}
	if (!timer) timer = setInterval(() => loadFx(), 60 * 60 * 1000);
}

export function stopFx() {
	if (timer) clearInterval(timer);
	timer = null;
	fx.currency = 'USD';
}

/** Display units per USD (1 for USD). rateUsdPerEur overrides the live rate (journal: the trade date's rate). */
export function factor(rateUsdPerEur?: number | null): number {
	if (fx.currency !== 'EUR') return 1;
	const r = rateUsdPerEur ?? fx.usdPerEur;
	return r > 0 ? 1 / r : 1;
}

export function fromUsd(v: number | null | undefined, rate?: number | null): number | null {
	if (v == null || Number.isNaN(Number(v))) return null;
	return Number(v) * factor(rate);
}

export function toUsd(v: number | null | undefined): number | null {
	if (v == null || Number.isNaN(Number(v))) return null;
	return Number(v) / factor();
}

export const SYMBOL: Record<string, string> = { USD: '$', EUR: '€' };
export const sym = () => SYMBOL[fx.currency] ?? fx.currency;

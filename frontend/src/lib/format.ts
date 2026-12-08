import { fx, fromUsd } from './fx.svelte';

/** A USD share price, shown in the display currency (number only; the top bar says which currency). */
export function price(v: number | null | undefined, rateUsdPerEur?: number | null): string {
	const d = fromUsd(v, rateUsdPerEur);
	if (d == null) return '—';
	return d >= 1 ? d.toFixed(2) : d.toFixed(4);
}

/** A price already in the display currency (no conversion). */
export function plainPrice(v: number | null | undefined): string {
	if (v == null || Number.isNaN(Number(v))) return '—';
	const n = Number(v);
	return n >= 1 ? n.toFixed(2) : n.toFixed(4);
}

export function pct(v: number | null | undefined, digits = 1): string {
	if (v == null || Number.isNaN(v)) return '—';
	return `${v > 0 ? '+' : ''}${v.toFixed(digits)}%`;
}

export function compact(v: number | null | undefined): string {
	if (v == null || Number.isNaN(v)) return '—';
	const a = Math.abs(v);
	if (a >= 1e9) return (v / 1e9).toFixed(2) + 'B';
	if (a >= 1e6) return (v / 1e6).toFixed(a >= 1e7 ? 1 : 2) + 'M';
	if (a >= 1e3) return (v / 1e3).toFixed(0) + 'K';
	return String(Math.round(v));
}

/** A USD amount, converted to the display currency at the live rate (or the given USD-per-EUR rate). */
export function money(v: number | null | undefined, rateUsdPerEur?: number | null): string {
	return amount(fromUsd(v, rateUsdPerEur), fx.currency);
}

/**
 * An amount in the currency the broker reports for the account (an IBKR account in EUR: EUR), shown in the display
 * currency; a currency without a rate (e.g. CHF) is shown as it is. No currency: the bare number, never assumed USD.
 */
export function accountMoney(v: number | null | undefined, currency: string | null | undefined): string {
	if (!currency) return v == null || Number.isNaN(Number(v)) ? '—' : Number(v).toLocaleString('en-US', { maximumFractionDigits: 2 });
	const c = currency.toUpperCase();
	if (c === 'USD') return money(v);
	if (c === fx.currency) return amount(v, c);
	if (c === 'EUR' && fx.currency === 'USD' && fx.usdPerEur > 0) return amount(v == null ? v : Number(v) * fx.usdPerEur, 'USD');
	return amount(v, c);
}

/** An amount that is already in `currency` (e.g. converted by the server). */
export function amount(v: number | null | undefined, currency: string = fx.currency): string {
	if (v == null || Number.isNaN(Number(v))) return '—';
	return Number(v).toLocaleString('en-US', { style: 'currency', currency });
}

/** The USD original, for tooltips: "$1,234.56". */
export function usd(v: number | null | undefined): string {
	return amount(v, 'USD');
}

export function timeAgo(iso: string | null | undefined): string {
	if (!iso) return '';
	const s = (Date.now() - Date.parse(iso)) / 1000;
	if (s < 60) return `${Math.max(0, Math.round(s))}s`;
	if (s < 3600) return `${Math.round(s / 60)}m`;
	if (s < 86400) return `${Math.round(s / 3600)}h`;
	return `${Math.round(s / 86400)}d`;
}

export function nyTime(iso: string | null | undefined, seconds = false): string {
	if (!iso) return '';
	return new Date(iso).toLocaleTimeString('en-US', {
		timeZone: 'America/New_York',
		hour12: false,
		hour: '2-digit',
		minute: '2-digit',
		...(seconds ? { second: '2-digit' } : {})
	});
}

/** Only http(s) links may become an href (news/feed URLs are third-party data). */
export function safeUrl(u: string | null | undefined): string | undefined {
	return u && /^https?:\/\//i.test(u) ? u : undefined;
}

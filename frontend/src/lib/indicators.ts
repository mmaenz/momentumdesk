import type { Bar } from './types';

export interface Point {
	time: number;
	value: number;
}

/** Offset in seconds that turns UTC epoch seconds into New York wall-clock seconds (charts render UTC). */
export function nyOffset(epochSec: number): number {
	const d = new Date(epochSec * 1000);
	const parts = new Intl.DateTimeFormat('en-US', {
		timeZone: 'America/New_York',
		hourCycle: 'h23',
		year: 'numeric',
		month: '2-digit',
		day: '2-digit',
		hour: '2-digit',
		minute: '2-digit',
		second: '2-digit'
	}).formatToParts(d);
	const get = (t: string) => Number(parts.find((p) => p.type === t)?.value);
	const asUtc = Date.UTC(get('year'), get('month') - 1, get('day'), get('hour'), get('minute'), get('second'));
	return Math.round((asUtc - d.getTime()) / 1000);
}

export function chartTime(iso: string): number {
	const s = Math.floor(Date.parse(iso) / 1000);
	return s + nyOffset(s);
}

export function ema(values: number[], period: number): (number | null)[] {
	const k = 2 / (period + 1);
	const out: (number | null)[] = [];
	let prev: number | null = null;
	values.forEach((v, i) => {
		if (i < period - 1) {
			out.push(null);
			return;
		}
		if (prev == null) prev = values.slice(0, period).reduce((a, b) => a + b, 0) / period;
		else prev = v * k + prev * (1 - k);
		out.push(prev);
	});
	return out;
}

/** Session VWAP that resets each New York trading day. */
export function vwap(bars: Bar[]): number[] {
	let pv = 0;
	let vol = 0;
	let day = '';
	return bars.map((b) => {
		const d = new Date(b.t).toLocaleDateString('en-US', { timeZone: 'America/New_York' });
		if (d !== day) {
			day = d;
			pv = 0;
			vol = 0;
		}
		const typical = (b.h + b.l + b.c) / 3;
		pv += typical * b.v;
		vol += b.v;
		return vol > 0 ? pv / vol : b.c;
	});
}

export function macd(values: number[], fast = 12, slow = 26, signal = 9) {
	const f = ema(values, fast);
	const s = ema(values, slow);
	const line = values.map((_, i) => (f[i] != null && s[i] != null ? f[i]! - s[i]! : null));
	const valid = line.filter((v): v is number => v != null);
	const sig = ema(valid, signal);
	const offset = line.length - valid.length;
	return line.map((v, i) => {
		const sv = i - offset >= 0 ? sig[i - offset] : null;
		return { macd: v, signal: sv, hist: v != null && sv != null ? v - sv : null };
	});
}

/** Shares for a fixed dollar risk between entry and stop. */
export function positionSize(risk: number, entry: number, stop: number): number {
	const perShare = Math.abs(entry - stop);
	if (!(perShare > 0) || !(risk > 0)) return 0;
	return Math.floor(risk / perShare);
}

export function beep(freq = 880, ms = 140) {
	try {
		const ctx = new AudioContext();
		const osc = ctx.createOscillator();
		const gain = ctx.createGain();
		osc.frequency.value = freq;
		gain.gain.value = 0.08;
		osc.connect(gain).connect(ctx.destination);
		osc.start();
		osc.stop(ctx.currentTime + ms / 1000);
		osc.onended = () => ctx.close();
	} catch {
		/* audio unavailable */
	}
}

/** Bollinger Bands: SMA(period) ± mult × population standard deviation (the usual 20, 2). */
export function bollinger(values: number[], period = 20, mult = 2) {
	return values.map((_, i) => {
		if (i < period - 1) return { mid: null, upper: null, lower: null };
		const win = values.slice(i - period + 1, i + 1);
		const mid = win.reduce((a, b) => a + b, 0) / period;
		const sd = Math.sqrt(win.reduce((a, b) => a + (b - mid) ** 2, 0) / period);
		return { mid, upper: mid + mult * sd, lower: mid - mult * sd };
	});
}

<script lang="ts">
	import { onDestroy } from 'svelte';
	import { api, errorText } from '$lib/api';
	import { subscribe } from '$lib/stream.svelte';
	import { watchQuote } from '$lib/quotes.svelte';
	import { activeBroker } from '$lib/session.svelte';
	import { bollinger, chartTime, ema, macd, vwap } from '$lib/indicators';
	import { CandleChart, type LineSeries, type PriceLevel } from '$lib/chart/CandleChart';
	import MarketClock from './MarketClock.svelte';
	import { fx, factor } from '$lib/fx.svelte';
	import type { Bar, Levels, Snapshot, Trade } from '$lib/types';

	/** onprice: the last close and the symbol it belongs to (the caller ignores another symbol's price) */
	let { symbol, levels = {}, onprice }: { symbol: string; levels?: Levels; onprice?: (p: number, sym: string) => void } = $props();
	/** the symbol the loaded bars belong to: until the new symbol's bars arrive, they are still the previous one's */
	let barsFor = '';

	const FRAMES = ['1Min', '5Min', '15Min', '1Hour', '1Day'];
	const FRAME_SEC: Record<string, number> = { '1Min': 60, '5Min': 300, '15Min': 900, '1Hour': 3600, '1Day': 86400 };
	/** bars are re-read this often so volume and closed bars match the market exactly */
	const RESYNC_MS = 60_000;
	/** renew the stream subscription well before the server's 15 minutes run out */
	const FOCUS_MS = 5 * 60_000;
	let timeframe = $state('1Min');
	let el: HTMLDivElement;
	let chart = $state.raw<CandleChart | null>(null);
	let error = $state('');
	let loading = $state(false);
	let legend = $state(
		(() => {
			const d = { ema9: true, ema20: true, vwap: true, bb: true, macd: true };
			try {
				return { ...d, ...JSON.parse(localStorage.getItem('md.chart.legend') ?? '{}') };
			} catch {
				return d;
			}
		})()
	);
	$effect(() => {
		try {
			localStorage.setItem('md.chart.legend', JSON.stringify(legend));
		} catch {
			/* ignore */
		}
	});

	const broker = $derived(activeBroker());
	let bars: Bar[] = [];
	/** time of the last live print that moved the price or had volume (0: none yet for this symbol/timeframe) */
	let lastLive = 0;
	/** start of a candle opened at its boundary that has had no trade yet: the first one sets its open */
	let emptyStart: number | null = null;

	const UP = '#22c55e';
	const DOWN = '#ef4444';

	$effect(() => {
		const c = new CandleChart(el);
		chart = c;
		return () => {
			c.destroy();
			chart = null;
		};
	});

	/** Bars stay USD; the chart draws them in the display currency (EMA/VWAP/MACD scale linearly, so they match). */
	function render(fit: boolean) {
		if (!chart) return;
		const k = factor();
		const closes = bars.map((b) => b.c * k);
		const overlays: LineSeries[] = [];
		if (legend.bb) {
			const bb = bollinger(closes);
			overlays.push({ values: bb.map((b) => b.upper), color: 'rgba(148,163,184,.75)' });
			overlays.push({ values: bb.map((b) => b.mid), color: 'rgba(148,163,184,.5)', dash: [4, 4] });
			overlays.push({ values: bb.map((b) => b.lower), color: 'rgba(148,163,184,.75)' });
		}
		if (legend.ema9) overlays.push({ values: ema(closes, 9), color: '#f59e0b' });
		if (legend.ema20) overlays.push({ values: ema(closes, 20), color: '#a855f7' });
		if (legend.vwap && timeframe !== '1Day') overlays.push({ values: vwap(bars).map((v) => v * k), color: '#38bdf8', width: 2 });
		const md = macd(closes);
		const lv: PriceLevel[] = [];
		const add = (price: number | null | undefined, color: string, title: string) => {
			if (price && price > 0) lv.push({ price: price * k, color, title });
		};
		add(levels.entry, '#3b82f6', 'Entry');
		add(levels.stop, DOWN, 'Stop');
		add(levels.target, UP, 'Target');
		chart.setData(
			{
				time: bars.map((b) => chartTime(b.t)),
				open: bars.map((b) => b.o * k),
				high: bars.map((b) => b.h * k),
				low: bars.map((b) => b.l * k),
				close: closes,
				volume: bars.map((b) => b.v),
				overlays,
				macd: { macd: md.map((x) => x.macd), signal: md.map((x) => x.signal), hist: md.map((x) => x.hist) },
				levels: lv,
				daily: timeframe === '1Day',
				recorded: bars.map((b) => !!b.recorded)
			},
			fit
		);
		if (bars.length && barsFor) onprice?.(bars[bars.length - 1].c, barsFor);
	}

	let loadSeq = 0;
	async function load(sym: string, tf: string, brokerId: number, fit: boolean) {
		const seq = ++loadSeq;
		if (fit) loading = true;
		try {
			const next = await api.get<Bar[]>(`/api/market/bars/${sym}?timeframe=${tf}&broker=${brokerId}`);
			if (seq !== loadSeq) return;
			bars = fit ? next : merge(next);
			barsFor = sym;
			error = '';
			render(fit);
		} catch (e) {
			if (seq !== loadSeq) return;
			if (fit) {
				bars = [];
				barsFor = '';
				render(true);
			}
			error = errorText(e);
		} finally {
			if (seq === loadSeq) loading = false;
		}
	}

	const iso = (ms: number) => new Date(ms).toISOString().replace('.000Z', 'Z');

	/** Replaces the bar with the same start (also an earlier one: a closed minute bar arriving after the next began). */
	function upsert(bar: Bar) {
		const t = Date.parse(bar.t);
		const last = bars[bars.length - 1];
		if (!last || t > Date.parse(last.t)) {
			bars.push(bar);
		} else {
			let i = bars.length - 1;
			while (i >= 0 && Date.parse(bars[i].t) > t) i--;
			if (i < 0 || Date.parse(bars[i].t) !== t) return;
			bars[i] = bar;
			if (emptyStart === t) emptyStart = null;
		}
		render(false);
	}

	/**
	 * A resync keeps what the live data already shows: candles newer than the server's last one (no trade yet, or a
	 * delayed feed) stay, and the forming candle keeps its live close and the wider of both ranges.
	 */
	function merge(fresh: Bar[]): Bar[] {
		if (!fresh.length) return bars;
		const lastT = Date.parse(fresh[fresh.length - 1].t);
		if (emptyStart != null && emptyStart <= lastT) emptyStart = null; // the server has its trades
		const out = fresh.slice();
		const local = bars.find((b) => Date.parse(b.t) === lastT);
		if (local && lastLive >= lastT) {
			const f = out[out.length - 1];
			out[out.length - 1] = { ...f, h: Math.max(f.h, local.h), l: Math.min(f.l, local.l), c: local.c, v: Math.max(f.v, local.v) };
		}
		return out.concat(bars.filter((b) => Date.parse(b.t) > lastT));
	}

	/**
	 * Opens the next candle exactly at its boundary, while the symbol trades (a live price within the last 15 minutes,
	 * or two candles on the hourly chart): flat at the last close, until its first trade sets the open. Daily candles
	 * start with the day's first trade instead.
	 */
	function boundaries(tf: string): () => void {
		const ms = FRAME_SEC[tf] * 1000;
		let timer: ReturnType<typeof setTimeout>;
		const next = (now: number) => {
			const last = bars[bars.length - 1];
			const start = last ? Date.parse(last.t) : Math.floor(now / ms) * ms;
			return start + (Math.floor((now - start) / ms) + 1) * ms;
		};
		const tick = () => {
			const now = Date.now();
			const last = bars[bars.length - 1];
			if (last && lastLive > 0 && now - lastLive < Math.max(2 * ms, 15 * 60_000)) {
				const start = Date.parse(last.t);
				const t = start + Math.floor((now - start) / ms) * ms;
				if (t > start) {
					upsert({ t: iso(t), o: last.c, h: last.c, l: last.c, c: last.c, v: 0, vw: last.c });
					emptyStart = t;
				}
			}
			schedule();
		};
		// a few ms after the boundary, so the clock is surely past it
		const schedule = () => {
			const now = Date.now();
			timer = setTimeout(tick, Math.max(50, next(now) - now + 20));
		};
		if (tf !== '1Day') schedule();
		return () => clearTimeout(timer);
	}

	/**
	 * Folds a price print into the bar of its period, in every timeframe: while the period of the last bar runs, it
	 * updates that bar; once it is over, the next print starts a new bar (aligned to the last bar's start, so hours and
	 * days keep the broker's boundaries), unless {@link boundaries} already opened it. The periodic resync then
	 * replaces closed bars with the broker's own ones.
	 */
	function print(price: number, at: number, size: number, tf: string) {
		if (!(price > 0)) return;
		const last = bars[bars.length - 1];
		const ms = FRAME_SEC[tf] * 1000;
		// (an unchanged price without volume, e.g. a quote after the close, is no sign of trading)
		const moved = size > 0 || price !== last?.c;
		if (moved) lastLive = Math.max(lastLive, at);
		if (!last) {
			upsert({ t: iso(Math.floor(at / ms) * ms), o: price, h: price, l: price, c: price, v: size, vw: price });
			return;
		}
		const start = Date.parse(last.t);
		if (at < start) return;
		if (at - start < ms) {
			if (emptyStart === start) {
				if (!moved) return;
				emptyStart = null; // the candle's first trade
				upsert({ ...last, o: price, h: price, l: price, c: price, v: size, recorded: undefined });
			} else {
				// (live data: a recorded bar it continues is shown as live from now on)
				upsert({ ...last, h: Math.max(last.h, price), l: Math.min(last.l, price), c: price, v: last.v + size, recorded: undefined });
			}
		} else if (moved) {
			emptyStart = null;
			upsert({ t: iso(start + Math.floor((at - start) / ms) * ms), o: price, h: price, l: price, c: price, v: size, vw: price });
		}
	}

	$effect(() => {
		const sym = symbol;
		const tf = timeframe;
		const b = broker;
		if (!sym || !chart) return;
		if (!b) {
			bars = [];
			render(true);
			error = 'Select a broker above to load market data.';
			return;
		}
		const id = b.id;
		lastLive = 0;
		emptyStart = null;
		// the previous symbol's bars must not report a price or get this symbol's live prints
		if (barsFor !== sym) {
			barsFor = '';
			bars = [];
		}
		load(sym, tf, id, true);
		const resync = setInterval(() => load(sym, tf, id, false), RESYNC_MS);
		const offs: (() => void)[] = [() => clearInterval(resync), boundaries(tf)];

		if (b.type === 'ALPACA') {
			// Alpaca's realtime stream: every trade and closed minute bar (volume included)
			// the server keeps a symbol streaming for 15 minutes per request: renewed while the chart shows it
			const focus = () => api.post(`/api/market/focus/${sym}`).catch(() => {});
			focus();
			const refocus = setInterval(focus, FOCUS_MS);
			offs.push(() => clearInterval(refocus));
			if (tf === '1Min') offs.push(subscribe(`/topic/bars/${sym}`, (bar: Bar) => upsert(bar)));
			offs.push(subscribe(`/topic/trades/${sym}`, (t: Trade) => print(t.price, Date.parse(t.time), t.size, tf)));
			// quotes keep the price moving if the stream is not running; volume comes from the stream and resyncs
			offs.push(watchQuote(sym, id, (q: Snapshot) => print(q.lastPrice, Date.now(), 0, tf)));
		} else {
			// IBKR: polled snapshots; volume = growth of the day's volume between polls
			let dayVol: number | null = null;
			offs.push(
				watchQuote(sym, id, (q: Snapshot) => {
					const v = q.dailyBar?.v ?? 0;
					const size = dayVol != null && v > dayVol ? v - dayVol : 0;
					if (v > 0) dayVol = v;
					print(q.lastPrice, Date.now(), size, tf);
				})
			);
		}
		return () => {
			loadSeq++;
			offs.forEach((off) => off());
		};
	});

	$effect(() => {
		// re-render on indicator toggles, price levels and currency / rate changes
		fx.currency;
		fx.usdPerEur;
		legend.ema9;
		legend.ema20;
		legend.vwap;
		legend.bb;
		levels.entry;
		levels.stop;
		levels.target;
		if (chart && bars.length) render(false);
	});

	$effect(() => {
		chart?.setMacdVisible(legend.macd);
	});

	onDestroy(() => loadSeq++);
</script>

<div class="chart-box">
	<div class="toolbar">
		<div class="row">
			{#each FRAMES as f}
				<button class="small" class:active={f === timeframe} onclick={() => (timeframe = f)}>{f.replace('Min', 'm').replace('Hour', 'h').replace('Day', 'D')}</button>
			{/each}
		</div>
		<div class="row legend">
			<label class="check"><input type="checkbox" bind:checked={legend.ema9} /><span style="color:#f59e0b">EMA 9</span></label>
			<label class="check"><input type="checkbox" bind:checked={legend.ema20} /><span style="color:#a855f7">EMA 20</span></label>
			<label class="check"><input type="checkbox" bind:checked={legend.vwap} /><span style="color:#38bdf8">VWAP</span></label>
			<label class="check" title="Bollinger Bands (20, 2)"><input type="checkbox" bind:checked={legend.bb} /><span style="color:#94a3b8">BB</span></label>
			<label class="check" title="MACD (12, 26, 9)"><input type="checkbox" bind:checked={legend.macd} /><span style="color:#3b82f6">MACD</span></label>
			{#if loading}<span class="muted">loading…</span>{/if}
			{#if broker}<span class="muted src" title="Market data source">{broker.type === 'IBKR' ? 'IBKR' : 'Alpaca'} data</span>{/if}
		</div>
		<MarketClock />
	</div>
	{#if error}<div class="error">{error}</div>{/if}
	<div class="chart" class:with-macd={legend.macd} bind:this={el}></div>
</div>

<style>
	.chart-box {
		display: flex;
		flex-direction: column;
		gap: 6px;
	}
	.toolbar {
		display: flex;
		justify-content: space-between;
		flex-wrap: wrap;
		gap: 6px;
	}
	.toolbar button.active {
		background: var(--accent);
		border-color: var(--accent);
		color: white;
	}
	.legend {
		font-size: 11px;
	}
	.src {
		font-size: 10px;
		text-transform: uppercase;
		letter-spacing: 0.04em;
	}
	.chart {
		height: 420px;
		width: 100%;
		border-radius: 4px;
		overflow: hidden;
	}
	.chart.with-macd {
		height: 450px;
	}
	@media (max-width: 700px) {
		.chart,
		.chart.with-macd {
			height: 330px;
		}
	}
</style>

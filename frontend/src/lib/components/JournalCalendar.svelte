<script lang="ts">
	import { amount, plainPrice, usd } from '$lib/format';
	import { fx } from '$lib/fx.svelte';
	import type { JournalEntry } from '$lib/types';

	let { entries, onedit }: { entries: JournalEntry[]; onedit?: (e: JournalEntry) => void } = $props();

	/**
	 * Trading day (New York) of an entry: a closed trade counts on the day it was closed (when its P&L is realized),
	 * an open one on the day it was opened.
	 */
	const nyDay = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/New_York', year: 'numeric', month: '2-digit', day: '2-digit' });
	const dayOf = (e: JournalEntry) => nyDay.format(new Date(e.exitTime ?? e.entryTime));
	const pnlOf = (e: JournalEntry) => (e.pnlConverted ?? e.pnl) == null ? null : Number(e.pnlConverted ?? e.pnl);

	interface Day {
		trades: JournalEntry[];
		pnl: number;
		closed: number;
	}

	const byDay = $derived.by(() => {
		const m = new Map<string, Day>();
		for (const e of entries) {
			const k = dayOf(e);
			let d = m.get(k);
			if (!d) m.set(k, (d = { trades: [], pnl: 0, closed: 0 }));
			d.trades.push(e);
			const p = pnlOf(e);
			if (p != null) {
				d.pnl += p;
				d.closed++;
			}
		}
		for (const d of m.values()) d.trades.sort((a, b) => Date.parse(a.entryTime) - Date.parse(b.entryTime));
		return m;
	});

	const today = nyDay.format(new Date());
	let year = $state(Number(today.slice(0, 4)));
	let month = $state(Number(today.slice(5, 7)) - 1); // 0-based
	let selected = $state<string | null>(null);

	const key = (y: number, m: number, d: number) => `${y}-${String(m + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`;

	/** Weeks of the month, Monday first; null pads the days of the neighbouring months. */
	const weeks = $derived.by(() => {
		const first = new Date(Date.UTC(year, month, 1));
		const days = new Date(Date.UTC(year, month + 1, 0)).getUTCDate();
		const lead = (first.getUTCDay() + 6) % 7;
		const cells: (string | null)[] = Array(lead).fill(null);
		for (let d = 1; d <= days; d++) cells.push(key(year, month, d));
		while (cells.length % 7) cells.push(null);
		const out: (string | null)[][] = [];
		for (let i = 0; i < cells.length; i += 7) out.push(cells.slice(i, i + 7));
		return out;
	});

	const monthTotal = $derived.by(() => {
		const prefix = key(year, month, 1).slice(0, 8);
		let pnl = 0, trades = 0, green = 0, red = 0;
		for (const [k, d] of byDay) {
			if (!k.startsWith(prefix)) continue;
			pnl += d.pnl;
			trades += d.trades.length;
			if (d.closed && d.pnl > 0) green++;
			else if (d.closed && d.pnl < 0) red++;
		}
		return { pnl, trades, green, red };
	});

	const title = $derived(new Date(Date.UTC(year, month, 1)).toLocaleDateString('en-US', { month: 'long', year: 'numeric', timeZone: 'UTC' }));

	function shift(n: number) {
		const m = month + n;
		year += Math.floor(m / 12);
		month = ((m % 12) + 12) % 12;
		selected = null;
	}

	function goToday() {
		year = Number(today.slice(0, 4));
		month = Number(today.slice(5, 7)) - 1;
		selected = today;
	}

	const tone = (d: Day | undefined) => (!d ? 'none' : !d.closed || d.pnl === 0 ? 'flat' : d.pnl > 0 ? 'win' : 'loss');
	const compact = (v: number) =>
		Math.abs(v) >= 1000
			? `${v < 0 ? '-' : '+'}${(Math.abs(v) / 1000).toFixed(1)}k`
			: `${v < 0 ? '-' : '+'}${Math.abs(v).toFixed(0)}`;

	const sel = $derived(selected ? byDay.get(selected) : undefined);
	const selTitle = $derived(
		selected ? new Date(selected + 'T12:00:00Z').toLocaleDateString('en-US', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' }) : ''
	);
</script>

<section class="panel">
	<div class="panel-head">
		<h3>Calendar</h3>
		<div class="row nav">
			<button class="small" onclick={() => shift(-1)} aria-label="Previous month">‹</button>
			<strong class="month">{title}</strong>
			<button class="small" onclick={() => shift(1)} aria-label="Next month">›</button>
			<button class="small ghost" onclick={goToday}>Today</button>
		</div>
		<div class="muted summary">
			{monthTotal.trades} trades ·
			<span class="up">{monthTotal.green} green</span> /
			<span class="down">{monthTotal.red} red</span> days ·
			<strong class:up={monthTotal.pnl > 0} class:down={monthTotal.pnl < 0}>{amount(monthTotal.pnl, fx.currency)}</strong>
		</div>
	</div>

	<div class="cal" role="grid" aria-label="Trading days of {title}">
		{#each ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'] as w}<div class="wd muted">{w}</div>{/each}
		{#each weeks as week}
			{#each week as k}
				{#if k}
					{@const d = byDay.get(k)}
					<button
						class="day {tone(d)}"
						class:today={k === today}
						class:sel={k === selected}
						onclick={() => (selected = selected === k ? null : k)}
						title={d ? `${d.trades.length} trade${d.trades.length === 1 ? '' : 's'} · ${amount(d.pnl, fx.currency)}` : 'No trades'}
					>
						<span class="dnum">{Number(k.slice(8))}</span>
						{#if d}
							<span class="pnl">{d.closed ? compact(d.pnl) : 'open'}</span>
							<span class="count">{d.trades.length} trade{d.trades.length === 1 ? '' : 's'}</span>
						{/if}
					</button>
				{:else}
					<div class="pad"></div>
				{/if}
			{/each}
		{/each}
	</div>
	<p class="muted hint">Days are New York trading days: a closed trade counts on the day it was closed, an open one on the day it was opened. All accounts together.</p>

	{#if selected}
		<div class="detail">
			<div class="panel-head">
				<h4>{selTitle}</h4>
				{#if sel}
					<span>{sel.trades.length} trade{sel.trades.length === 1 ? '' : 's'} ·
						<strong class:up={sel.pnl > 0} class:down={sel.pnl < 0}>{amount(sel.pnl, fx.currency)}</strong></span>
				{/if}
				<button class="small ghost" onclick={() => (selected = null)} aria-label="Close">✕</button>
			</div>
			{#if sel}
				<div class="scroll">
					<table>
						<thead><tr><th>Entry</th><th>Exit</th><th>Symbol</th><th>Side</th><th class="num">Shares</th><th class="num">Entry</th><th class="num">Exit</th><th class="num">P&amp;L</th><th>Setup</th><th></th></tr></thead>
						<tbody>
							{#each sel.trades as e (e.id)}
								<tr>
									<td>{new Date(e.entryTime).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</td>
									<td>{e.exitTime ? new Date(e.exitTime).toLocaleString([], { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' }) : 'open'}</td>
									<td class="mono">{e.symbol}{#if e.source}<span class="muted" title="Imported from {e.source}"> ⇣</span>{/if}</td>
									<td>{e.side}</td>
									<td class="num">{e.qty}</td>
									<td class="num" title="{usd(e.entryPrice)} as traded">{plainPrice(e.entryPriceConverted)}</td>
									<td class="num">{e.exitPrice == null ? '—' : plainPrice(e.exitPriceConverted)}</td>
									<td class="num" class:up={Number(e.pnl) > 0} class:down={Number(e.pnl) < 0} title="{usd(e.pnl)} in USD">{amount(e.pnlConverted, e.currency)}</td>
									<td>{e.setup ?? ''}</td>
									<td class="num">{#if onedit}<button class="small" onclick={() => onedit(e)}>Edit</button>{/if}</td>
								</tr>
							{/each}
						</tbody>
					</table>
				</div>
			{:else}
				<p class="muted">No trades on this day.</p>
			{/if}
		</div>
	{/if}
</section>

<style>
	.panel-head {
		flex-wrap: wrap;
		gap: 10px;
	}
	.nav {
		gap: 6px;
		align-items: center;
	}
	.month {
		min-width: 130px;
		text-align: center;
	}
	.summary {
		font-size: 12px;
	}
	.cal {
		display: grid;
		grid-template-columns: repeat(7, minmax(0, 1fr));
		gap: 4px;
	}
	.wd {
		font-size: 11px;
		text-align: center;
		padding-bottom: 2px;
	}
	.day {
		display: grid;
		grid-template-rows: auto 1fr auto;
		justify-items: start;
		min-height: 64px;
		padding: 5px 7px;
		border: 1px solid var(--border);
		border-radius: 4px;
		background: var(--panel-2);
		color: var(--muted);
		text-align: left;
		cursor: pointer;
		font: inherit;
	}
	.day:hover {
		border-color: var(--muted);
	}
	.day.none {
		background: rgba(125, 136, 153, 0.08);
	}
	.day.win {
		background: rgba(34, 197, 94, 0.18);
		border-color: rgba(34, 197, 94, 0.5);
		color: var(--text);
	}
	.day.loss {
		background: rgba(239, 68, 68, 0.18);
		border-color: rgba(239, 68, 68, 0.5);
		color: var(--text);
	}
	.day.flat {
		background: rgba(125, 136, 153, 0.22);
		color: var(--text);
	}
	.day.today .dnum {
		color: var(--accent);
		font-weight: 700;
	}
	.day.sel {
		outline: 2px solid var(--accent);
		outline-offset: -1px;
	}
	.dnum {
		font-size: 11px;
	}
	.pnl {
		align-self: center;
		font-weight: 600;
		font-variant-numeric: tabular-nums;
	}
	.win .pnl {
		color: var(--up);
	}
	.loss .pnl {
		color: var(--down);
	}
	.count {
		font-size: 11px;
	}
	.hint {
		font-size: 11px;
		margin: 6px 0 0;
	}
	.detail {
		margin-top: 12px;
		border-top: 1px solid var(--border);
		padding-top: 10px;
	}
	.detail h4 {
		margin: 0;
		flex: 1;
	}
	@media (max-width: 700px) {
		.day {
			min-height: 48px;
			padding: 3px 4px;
		}
		.pnl {
			font-size: 11px;
		}
		.count {
			font-size: 10px;
		}
	}
</style>

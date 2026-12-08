<script lang="ts">
	import { api } from '$lib/api';
	import { activeBroker, selectSymbol, session } from '$lib/session.svelte';
	import { compact, pct, price } from '$lib/format';
	import ScannerTable from '$lib/components/ScannerTable.svelte';
	import PriceChart from '$lib/components/PriceChart.svelte';
	import OrderTicket from '$lib/components/OrderTicket.svelte';
	import Tape from '$lib/components/Tape.svelte';
	import NewsFeed from '$lib/components/NewsFeed.svelte';
	import Watchlist from '$lib/components/Watchlist.svelte';
	import AlertsPanel from '$lib/components/AlertsPanel.svelte';
	import BrokerToggle from '$lib/components/BrokerToggle.svelte';
	import type { Levels } from '$lib/types';

	interface SymbolInfo {
		symbol: string;
		companyName: string | null;
		floatShares: number | null;
		floatSource: string | null;
		snapshot: { lastPrice: number; prevDailyBar: { c: number } | null; dailyBar: { c: number; t: string } | null };
	}

	const symbol = $derived(session.selectedSymbol);
	const brokerId = $derived(activeBroker()?.id ?? null);
	let input = $state(session.selectedSymbol);
	let lastPrice = $state<number | null>(null);
	let info = $state<SymbolInfo | null>(null);
	let levels = $state<Levels>({});
	let newsMode = $state<'all' | 'symbol'>('all');

	function pick(s: string) {
		selectSymbol(s);
		input = s;
	}

	$effect(() => {
		const s = symbol;
		const b = brokerId;
		lastPrice = null;
		info = null;
		if (!s || b == null) return;
		let live = true;
		api.get<SymbolInfo>(`/api/market/symbol/${s}?broker=${b}`).then((r) => {
			if (!live) return;
			info = r;
			if (lastPrice == null && r.snapshot?.lastPrice > 0) lastPrice = r.snapshot.lastPrice;
		}).catch(() => {});
		return () => (live = false);
	});

	const prevClose = $derived.by(() => {
		const sn = info?.snapshot;
		if (!sn) return null;
		const today = new Date().toLocaleDateString('en-US', { timeZone: 'America/New_York' });
		const dayIsToday = sn.dailyBar && new Date(sn.dailyBar.t).toLocaleDateString('en-US', { timeZone: 'America/New_York' }) === today;
		return dayIsToday ? (sn.prevDailyBar?.c ?? null) : (sn.dailyBar?.c ?? null);
	});
	const change = $derived(lastPrice && prevClose ? (lastPrice / prevClose - 1) * 100 : null);
</script>

<div class="broker-bar">
	<BrokerToggle />
</div>

<div class="dash">
	<div class="col">
		<ScannerTable onselect={pick} selected={symbol} />
		<section class="panel">
			<div class="panel-head">
				<h3>Catalysts</h3>
				<div class="row">
					<button class="small" class:active={newsMode === 'all'} onclick={() => (newsMode = 'all')}>All tickers</button>
					<button class="small" class:active={newsMode === 'symbol'} onclick={() => (newsMode = 'symbol')} disabled={!symbol}>
						{symbol || 'Symbol'}
					</button>
				</div>
			</div>
			<NewsFeed symbol={newsMode === 'symbol' ? symbol : ''} onselect={pick} height="320px" />
		</section>
	</div>

	<div class="col">
		<section class="panel">
			<div class="panel-head">
				<form class="row" onsubmit={(e) => (e.preventDefault(), input.trim() && pick(input.trim()))}>
					<input class="symbol-input" bind:value={input} placeholder="Symbol" maxlength="10" />
				</form>
				{#if symbol}
					<div class="quote">
						<span class="last mono">{price(lastPrice)}</span>
						<span class:up={(change ?? 0) > 0} class:down={(change ?? 0) < 0}>{pct(change, 2)}</span>
						<span class="muted" title={info?.floatSource ?? ''}>Float {compact(info?.floatShares)}</span>
						{#if info?.companyName}<span class="muted name">{info.companyName}</span>{/if}
					</div>
				{/if}
			</div>
			{#if symbol}
				<PriceChart {symbol} {levels} onprice={(p) => (lastPrice = p)} />
			{:else}
				<div class="muted empty">Pick a symbol from the scanner or type one above.</div>
			{/if}
		</section>
		<div class="pair">
			<OrderTicket {symbol} {lastPrice} bind:levels />
			<Tape {symbol} />
		</div>
		<div class="pair">
			<Watchlist onselect={pick} current={symbol} />
			<AlertsPanel {symbol} {lastPrice} />
		</div>
	</div>
</div>

<style>
	.broker-bar {
		padding: 10px 16px 0;
	}
	.dash {
		display: grid;
		grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
		gap: 10px;
		padding: 10px 16px;
	}
	.col {
		display: grid;
		gap: 10px;
		align-content: start;
		min-width: 0;
	}
	.pair {
		display: grid;
		grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
		gap: 10px;
	}
	.symbol-input {
		width: 110px;
		font-family: var(--mono);
		font-weight: 700;
		text-transform: uppercase;
		font-size: 15px;
	}
	.quote {
		display: flex;
		gap: 12px;
		align-items: baseline;
		flex-wrap: wrap;
	}
	.last {
		font-size: 18px;
		font-weight: 700;
	}
	.name {
		max-width: 220px;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}
	.empty {
		padding: 60px 0;
		text-align: center;
	}
	button.active {
		background: var(--accent);
		border-color: var(--accent);
		color: white;
	}
	@media (max-width: 1100px) {
		.dash {
			grid-template-columns: minmax(0, 1fr);
		}
	}
	@media (max-width: 640px) {
		.dash {
			padding: 10px 16px;
		}
		.pair {
			grid-template-columns: minmax(0, 1fr);
		}
	}
</style>

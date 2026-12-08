<script lang="ts">
	import { subscribe } from '$lib/stream.svelte';
	import { watchQuote } from '$lib/quotes.svelte';
	import { activeBroker } from '$lib/session.svelte';
	import { nyTime, price } from '$lib/format';
	import type { Snapshot, Trade } from '$lib/types';

	let { symbol }: { symbol: string } = $props();
	let trades = $state<(Trade & { dir: number })[]>([]);
	const broker = $derived(activeBroker());

	function add(t: Trade) {
		const prev = trades[0]?.price;
		const dir = prev == null ? 0 : Math.sign(t.price - prev);
		trades = [{ ...t, dir }, ...trades].slice(0, 80);
	}

	$effect(() => {
		const sym = symbol;
		const b = broker;
		trades = [];
		if (!sym || !b) return;
		if (b.type === 'ALPACA') return subscribe(`/topic/trades/${sym}`, add);
		// IBKR's gateway has no trade-by-trade feed: list each change of last price / day volume from the polled quote
		let last: { price: number; vol: number } | null = null;
		return watchQuote(sym, b.id, (q: Snapshot) => {
			const vol = q.dailyBar?.v ?? 0;
			if (last && q.lastPrice === last.price && vol === last.vol) return;
			const size = last && vol > last.vol ? vol - last.vol : 0;
			if (last) add({ symbol: sym, price: q.lastPrice, size, time: new Date().toISOString() });
			last = { price: q.lastPrice, vol };
		});
	});
</script>

<section class="panel tape">
	<h3>Time &amp; sales</h3>
	<div class="scroll list mono">
		{#each trades as t}
			<div class="tick" class:up={t.dir > 0} class:down={t.dir < 0} class:big={t.size >= 1000}>
				<span class="muted">{nyTime(t.time, true)}</span>
				<span>{price(t.price)}</span>
				<span>{t.size}</span>
			</div>
		{:else}
			<div class="muted empty">Waiting for trades…</div>
		{/each}
	</div>
	<div class="muted foot">
		{#if broker?.type === 'IBKR'}IBKR snapshots every 2 s: price changes with the volume traded in between.
		{:else if broker}Alpaca stream (free IEX feed: a sample of trades, not the full tape).
		{:else}Select a broker to see trades.{/if}
	</div>
</section>

<style>
	.tape {
		display: flex;
		flex-direction: column;
	}
	.list {
		height: 260px;
		font-size: 12px;
	}
	.tick {
		display: grid;
		grid-template-columns: 1fr 1fr 0.7fr;
		gap: 6px;
		padding: 1px 2px;
	}
	.tick span:not(:first-child) {
		text-align: right;
	}
	.tick.big {
		font-weight: 700;
	}
	.empty {
		padding: 12px 0;
	}
	.foot {
		font-size: 10px;
		margin-top: 4px;
	}
</style>

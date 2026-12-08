<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import { price as fmt, timeAgo } from '$lib/format';
	import { sym, toUsd } from '$lib/fx.svelte';
	import type { PriceAlert } from '$lib/types';

	let { symbol, lastPrice }: { symbol: string; lastPrice: number | null } = $props();
	let alerts = $state<PriceAlert[]>([]);
	let target = $state<number | null>(null);
	let error = $state('');

	const load = () => api.get<PriceAlert[]>('/api/alerts').then((r) => (alerts = r.slice(0, 30)));
	onMount(() => {
		load();
		const t = setInterval(load, 20000);
		return () => clearInterval(t);
	});

	async function create() {
		if (!symbol || !target) return;
		// alerts are checked against USD trades: convert the typed price once
		const usdTarget = Number((toUsd(target) ?? target).toFixed(4));
		const direction = lastPrice != null && usdTarget < lastPrice ? 'BELOW' : 'ABOVE';
		try {
			await api.post('/api/alerts', { symbol, direction, price: usdTarget });
			target = null;
			error = '';
			load();
		} catch (e) {
			error = errorText(e);
		}
	}

	async function remove(id: number) {
		await api.del(`/api/alerts/${id}`);
		load();
	}
</script>

<section class="panel">
	<h3>Price alerts</h3>
	<form class="row" onsubmit={(e) => (e.preventDefault(), create())}>
		<input type="number" step="0.01" placeholder={symbol ? `${symbol} price (${sym()})` : 'Pick a symbol'} bind:value={target} style="flex:1" disabled={!symbol} />
		<button class="small" disabled={!symbol || !target}>Alert</button>
	</form>
	{#if error}<div class="error">{error}</div>{/if}
	<div class="list">
		{#each alerts as a (a.id)}
			<div class="item" class:muted={!a.active}>
				<span class="mono">{a.symbol}</span>
				<span>{a.direction === 'ABOVE' ? '≥' : '≤'} {fmt(a.price)}</span>
				<span class="muted">{a.active ? 'active' : `hit ${timeAgo(a.triggeredAt)} ago`}</span>
				<button class="ghost small" onclick={() => remove(a.id)} aria-label="Delete alert">✕</button>
			</div>
		{:else}
			<div class="muted">No alerts</div>
		{/each}
	</div>
</section>

<style>
	.list {
		display: grid;
		gap: 2px;
		margin-top: 8px;
		max-height: 160px;
		overflow: auto;
	}
	.item {
		display: grid;
		grid-template-columns: 60px 1fr auto auto;
		gap: 8px;
		align-items: center;
	}
	.item button {
		border: none;
	}
</style>

<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import { pct, price } from '$lib/format';
	import type { WatchlistItem } from '$lib/types';

	let { onselect, current = '' }: { onselect: (s: string) => void; current?: string } = $props();
	let items = $state<WatchlistItem[]>([]);
	let symbol = $state('');
	let error = $state('');

	const load = () =>
		api
			.get<WatchlistItem[]>('/api/watchlist')
			.then((r) => (items = r))
			.catch(() => {});
	/** prices move: the change since adding is refreshed while the tab is visible */
	const REFRESH_MS = 15_000;
	onMount(() => {
		load();
		const t = setInterval(() => !document.hidden && load(), REFRESH_MS);
		return () => clearInterval(t);
	});

	const trend = (w: WatchlistItem) => (w.changePct == null || w.changePct === 0 ? '' : w.changePct > 0 ? 'up' : 'down');
	function hint(w: WatchlistItem) {
		const since = w.createdAt ? new Date(w.createdAt).toLocaleString() : '';
		if (w.addedPrice == null) return `Added ${since} · price when added not known yet`;
		return `Added ${since} at ${price(w.addedPrice)} · now ${price(w.lastPrice)} (${pct(w.changePct, 2)})`;
	}

	async function add(sym: string) {
		if (!sym.trim()) return;
		try {
			await api.post('/api/watchlist', { symbol: sym.trim().toUpperCase() });
			symbol = '';
			error = '';
			load();
		} catch (e) {
			error = errorText(e);
		}
	}

	async function remove(id: number) {
		await api.del(`/api/watchlist/${id}`);
		load();
	}
</script>

<section class="panel">
	<div class="panel-head">
		<h3>Watchlist</h3>
		{#if current}<button class="small" onclick={() => add(current)}>+ {current}</button>{/if}
	</div>
	<form class="row" onsubmit={(e) => (e.preventDefault(), add(symbol))}>
		<input placeholder="Symbol" bind:value={symbol} maxlength="10" style="flex:1" />
		<button class="small">Add</button>
	</form>
	{#if error}<div class="error">{error}</div>{/if}
	<div class="list">
		{#each items as w (w.id)}
			<div class="item {trend(w)}" title={hint(w)}>
				<button class="ghost sym" onclick={() => onselect(w.symbol)}
					>{w.symbol}{#if w.changePct != null}<span class="chg">{pct(w.changePct)}</span>{/if}</button
				>
				<button class="ghost small x" onclick={() => remove(w.id)} aria-label="Remove {w.symbol}">✕</button>
			</div>
		{:else}
			<div class="muted">Empty</div>
		{/each}
	</div>
</section>

<style>
	.list {
		display: flex;
		flex-wrap: wrap;
		gap: 4px;
		margin-top: 8px;
	}
	.item {
		display: flex;
		border: 1px solid var(--border);
		border-radius: 4px;
	}
	.item button {
		border: none;
	}
	.sym {
		font-family: var(--mono);
		padding: 2px 8px;
	}
	.chg {
		margin-left: 6px;
		font-size: 11px;
	}
	/* green / red: up or down since the symbol was added */
	.item.up {
		border-color: color-mix(in srgb, var(--up) 55%, transparent);
		background: color-mix(in srgb, var(--up) 10%, transparent);
	}
	.item.up .sym {
		color: var(--up);
	}
	.item.down {
		border-color: color-mix(in srgb, var(--down) 55%, transparent);
		background: color-mix(in srgb, var(--down) 10%, transparent);
	}
	.item.down .sym {
		color: var(--down);
	}
	.x {
		color: var(--muted);
		padding: 2px 6px;
	}
</style>

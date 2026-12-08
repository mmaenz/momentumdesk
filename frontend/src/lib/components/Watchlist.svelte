<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import type { WatchlistItem } from '$lib/types';

	let { onselect, current = '' }: { onselect: (s: string) => void; current?: string } = $props();
	let items = $state<WatchlistItem[]>([]);
	let symbol = $state('');
	let error = $state('');

	const load = () => api.get<WatchlistItem[]>('/api/watchlist').then((r) => (items = r));
	onMount(load);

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
			<div class="item">
				<button class="ghost sym" onclick={() => onselect(w.symbol)}>{w.symbol}</button>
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
	.x {
		color: var(--muted);
		padding: 2px 6px;
	}
</style>

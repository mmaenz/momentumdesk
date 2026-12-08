<script lang="ts">
	import { goto } from '$app/navigation';
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import { auth } from '$lib/auth.svelte';
	import { timeAgo } from '$lib/format';
	import { ratings } from '$lib/ratings.svelte';
	import { selectSymbol } from '$lib/session.svelte';
	import NewsFeed from '$lib/components/NewsFeed.svelte';
	import type { NewsSource } from '$lib/types';

	let filter = $state('');
	let applied = $state('');
	let source = $state('');
	let ratingFilter = $state<'ALL' | 'POSITIVE' | 'NEGATIVE' | 'RATED'>('ALL');
	let sources = $state<NewsSource[]>([]);
	let sourcesError = $state('');
	let showSources = $state(false);
	const isAdmin = $derived(auth.user?.role === 'ADMIN');
	const aiOn = $derived(ratings.enabled);

	async function loadSources() {
		try {
			sources = await api.get<NewsSource[]>('/api/news/sources');
			sourcesError = '';
		} catch (e) {
			sourcesError = errorText(e);
		}
	}

	onMount(() => {
		loadSources();
		const t = setInterval(loadSources, 20000);
		return () => clearInterval(t);
	});

	async function toggle(s: NewsSource) {
		try {
			sources = await api.put<NewsSource[]>(`/api/news/sources/${s.id}`, { enabled: !s.enabled });
		} catch (e) {
			sourcesError = errorText(e);
		}
	}

	async function refresh(s: NewsSource) {
		try {
			sources = await api.post<NewsSource[]>(`/api/news/sources/${s.id}/refresh`);
			setTimeout(loadSources, 4000);
		} catch (e) {
			sourcesError = errorText(e);
		}
	}

	function statusOf(s: NewsSource) {
		if (!s.enabled) return { cls: 'muted', text: 'off' };
		if (s.unavailable) return { cls: 'warn', text: s.unavailable };
		if (s.lastError) return { cls: 'down', text: s.lastError };
		if (s.lastSuccess) return { cls: 'up', text: `ok · ${timeAgo(s.lastSuccess)}` };
		return { cls: 'muted', text: 'waiting…' };
	}

	const healthy = $derived(sources.filter((s) => s.enabled && !s.unavailable && !s.lastError && s.lastSuccess).length);
	const active = $derived(sources.filter((s) => s.enabled).length);
</script>

<div class="page">
	<section class="panel">
		<div class="panel-head">
			<h2>Press releases, filings, halts &amp; news</h2>
			<form class="row" onsubmit={(e) => (e.preventDefault(), (applied = filter.trim().toUpperCase()))}>
				<input placeholder="Filter by symbol" bind:value={filter} maxlength="10" />
				<button class="small">Filter</button>
				{#if applied}<button class="small ghost" onclick={() => ((filter = ''), (applied = ''))}>Clear</button>{/if}
				<select bind:value={source} title="Source" disabled={!!applied}>
					<option value="">All sources (tagged)</option>
					{#each sources as s (s.id)}<option value={s.id}>{s.name}</option>{/each}
				</select>
				{#if aiOn}
					<select bind:value={ratingFilter} title="AI rating">
						<option value="ALL">All ratings</option>
						<option value="POSITIVE">AI positive (4–5)</option>
						<option value="NEGATIVE">AI negative (1–2)</option>
						<option value="RATED">AI rated</option>
					</select>
				{/if}
				<button type="button" class="small ghost" onclick={() => (showSources = !showSources)}>
					Sources {healthy}/{active} {showSources ? '▴' : '▾'}
				</button>
			</form>
		</div>

		{#if showSources}
			<div class="sources">
				{#if sourcesError}<div class="error">{sourcesError}</div>{/if}
				<table>
					<thead>
						<tr><th>Source</th><th>Covers</th><th class="num">Every</th><th>Status</th><th class="num">Stored</th><th></th></tr>
					</thead>
					<tbody>
						{#each sources as s (s.id)}
							{@const st = statusOf(s)}
							<tr class:off={!s.enabled}>
								<td><button class="link" onclick={() => ((source = s.id), (applied = ''), (filter = ''))}>{s.name}</button></td>
								<td class="muted desc">{s.description}</td>
								<td class="num muted">{s.intervalSeconds >= 60 ? `${s.intervalSeconds / 60} min` : `${s.intervalSeconds} s`}</td>
								<td class="status {st.cls}" title={st.text}>{st.text}</td>
								<td class="num">{s.added}</td>
								<td class="num nowrap">
									{#if isAdmin}
										{#if s.enabled}<button class="small ghost" title="Poll now" onclick={() => refresh(s)}>↻</button>{/if}
										<button class="small" class:ghost={s.enabled} onclick={() => toggle(s)}>{s.enabled ? 'Disable' : 'Enable'}</button>
									{/if}
								</td>
							</tr>
						{/each}
					</tbody>
				</table>
				<p class="muted note">
					Business Wire has discontinued its public RSS feeds and GlobeNewswire blocks automated readers; their releases
					arrive through StockTitan and the Alpaca news API. Stored = new items since the backend started.
				</p>
			</div>
		{/if}

		<p class="muted">
			Only items with a recognised US ticker are listed unless a single source is selected. Click a ticker to open it on
			the dashboard.
			{#if aiOn}AI ratings use your provider from Profile → AI news rating; hover a rating for the reasoning.{:else}
				<a href="/profile#ai">Set up AI news rating</a> to get every item scored from very negative to very positive.{/if}
		</p>
		{#key `${applied}|${source}`}
			<NewsFeed
				symbol={applied}
				source={applied ? '' : source}
				filter={ratingFilter}
				limit={200}
				height="calc(100vh - 240px)"
				onselect={(s) => (selectSymbol(s), goto('/'))}
			/>
		{/key}
	</section>
</div>

<style>
	.sources {
		margin: 8px 0 12px;
		border: 1px solid var(--border);
		border-radius: var(--radius);
		padding: 8px;
		background: var(--panel-2);
		overflow-x: auto;
	}
	.desc {
		max-width: 420px;
		white-space: normal;
		font-size: 12px;
	}
	.status {
		max-width: 260px;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		font-size: 12px;
	}
	.up {
		color: var(--up);
	}
	.down {
		color: var(--down);
	}
	.warn {
		color: var(--warn);
	}
	tr.off td {
		opacity: 0.55;
	}
	.nowrap {
		white-space: nowrap;
	}
	.link {
		background: none;
		border: none;
		padding: 0;
		color: var(--text);
		cursor: pointer;
		text-align: left;
	}
	.link:hover {
		color: var(--accent);
	}
	.note {
		font-size: 12px;
		margin: 8px 0 0;
	}
</style>

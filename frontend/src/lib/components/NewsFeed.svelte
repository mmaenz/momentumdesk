<script lang="ts">
	import { api, errorText } from '$lib/api';
	import { subscribe } from '$lib/stream.svelte';
	import { nyTime, timeAgo, safeUrl } from '$lib/format';
	import { ratings, rateNow } from '$lib/ratings.svelte';
	import RatingBadge from './RatingBadge.svelte';
	import type { NewsItem, NewsKind } from '$lib/types';

	let {
		symbol = '',
		source = '',
		limit = 60,
		onselect,
		height = '360px',
		filter = 'ALL',
		showSummary = true
	}: {
		symbol?: string;
		source?: string;
		limit?: number;
		onselect?: (s: string) => void;
		height?: string;
		/** by the user's AI rating: POSITIVE = 4-5, NEGATIVE = 1-2, RATED = any score */
		filter?: 'ALL' | 'POSITIVE' | 'NEGATIVE' | 'RATED';
		showSummary?: boolean;
	} = $props();

	let items = $state<NewsItem[]>([]);
	let error = $state('');
	let rating = $state<Record<number, string>>({});

	const KIND: Record<NewsKind, string> = {
		PRESS_RELEASE: 'PR',
		NEWS: 'News',
		FILING: 'SEC',
		REGULATORY: 'Reg',
		HALT: 'HALT'
	};

	$effect(() => {
		const sym = symbol;
		const src = source;
		const q = sym ? `symbol=${encodeURIComponent(sym)}` : src ? `source=${encodeURIComponent(src)}` : 'taggedOnly=true';
		api
			.get<NewsItem[]>(`/api/news?${q}&limit=${limit}`)
			.then((r) => {
				items = r;
				r.forEach((n) => {
					if (n.rating) ratings.byNews[n.id] = n.rating;
				});
				error = '';
			})
			.catch((e) => (error = errorText(e)));
		const offNews = subscribe('/topic/news', (n: NewsItem) => {
			const keep = sym ? n.symbols.includes(sym) : src ? n.sourceId === src : n.symbols.length > 0;
			if (keep && !items.some((x) => x.id === n.id)) items = [n, ...items].slice(0, limit);
		});
		// a recording starts (item rated neutral or better) or ends (96 h after the item)
		const offRec = subscribe('/topic/recordings', (c: { newsIds: number[]; state: 'RECORDING' | 'RECORDED' }) => {
			const ids = new Set(c.newsIds);
			for (const n of items) if (ids.has(n.id)) n.recording = c.state;
		});
		return () => {
			offNews();
			offRec();
		};
	});

	const shown = $derived(
		filter === 'ALL'
			? items
			: items.filter((n) => {
					const s = ratings.byNews[n.id]?.score;
					if (s == null) return false;
					return filter === 'RATED' || (filter === 'POSITIVE' ? s >= 4 : s <= 2);
				})
	);

	async function rate(n: NewsItem) {
		rating[n.id] = '…';
		try {
			await rateNow(n.id);
			delete rating[n.id];
		} catch (e) {
			rating[n.id] = errorText(e);
		}
	}
</script>

<div class="scroll feed" style:max-height={height}>
	{#if error}<div class="error">{error}</div>{/if}
	{#each shown as n (n.id)}
		{@const r = ratings.byNews[n.id]}
		<article class:halt={n.kind === 'HALT'}>
			<div class="meta">
				<span class="time" title={n.publishedAt}>{nyTime(n.publishedAt)} · {timeAgo(n.publishedAt)}</span>
				<span class="kind k-{n.kind}">{KIND[n.kind] ?? n.kind}</span>
				{#each n.symbols as s}
					<button class="small sym" onclick={() => onselect?.(s)}>{s}</button>
				{/each}
				{#if r}
					<RatingBadge rating={r} />
					{#if r.shared && ratings.enabled && n.kind !== 'HALT'}
						<button class="small ghost rate again" title="Shared rating. Rate this item with your own AI; the result is shown only to you"
							disabled={rating[n.id] === '…'} onclick={() => rate(n)}>{rating[n.id] === '…' ? 'rating…' : '↻ my AI'}</button>
						{#if rating[n.id] && rating[n.id] !== '…'}<span class="error small-text">{rating[n.id]}</span>{/if}
					{/if}
				{:else if ratings.enabled && n.kind !== 'HALT' && n.symbols.length}
					<button class="small ghost rate" title="Rate this item with your AI provider now" disabled={rating[n.id] === '…'} onclick={() => rate(n)}>
						{rating[n.id] === '…' ? 'rating…' : 'AI rate'}
					</button>
					{#if rating[n.id] && rating[n.id] !== '…'}<span class="error small-text">{rating[n.id]}</span>{/if}
				{/if}
				{#if n.recording === 'RECORDING'}
					<span class="rec on" title="Prices of this item's symbols are being recorded for 96 hours after it, for everyone (charts can be scrolled back over them)">⏺ REC</span>
				{:else if n.recording === 'RECORDED'}
					<span class="rec" title="Prices around this item were recorded: the chart shows them in muted colours">recorded</span>
				{/if}
				<span class="muted src">{n.source}</span>
			</div>
			<a href={safeUrl(n.url)} target="_blank" rel="noopener noreferrer">{n.title}</a>
			{#if showSummary && r?.summary}
				<p class="ai">{r.summary}</p>
			{:else if n.kind === 'HALT' && n.summary}
				<p class="ai">{n.summary}</p>
			{/if}
		</article>
	{:else}
		<div class="muted">{filter !== 'ALL' ? 'No rated items match this filter yet.' : 'No news yet.'}</div>
	{/each}
</div>

<style>
	.feed {
		display: grid;
		gap: 2px;
		align-content: start;
	}
	.rec {
		font-size: 10px;
		padding: 1px 6px;
		border-radius: 3px;
		border: 1px solid #8f9a3c;
		color: #8f9a3c;
		letter-spacing: 0.03em;
	}
	span.rec.on {
		border-color: var(--down);
		color: var(--down);
		animation: rec 1.6s ease-in-out infinite;
	}
	@keyframes rec {
		50% {
			opacity: 0.45;
		}
	}
	@media (prefers-reduced-motion: reduce) {
		span.rec.on {
			animation: none;
		}
	}
	article {
		padding: 6px 2px;
		border-bottom: 1px solid var(--border);
	}
	article.halt a {
		color: var(--warn);
	}
	.meta {
		display: flex;
		gap: 6px;
		align-items: center;
		flex-wrap: wrap;
		font-size: 11px;
		margin-bottom: 2px;
	}
	.time {
		color: var(--warn);
	}
	.kind {
		font-size: 10px;
		text-transform: uppercase;
		letter-spacing: 0.04em;
		color: var(--muted);
		border: 1px solid var(--border);
		border-radius: 3px;
		padding: 0 4px;
	}
	.k-HALT {
		color: var(--warn);
		border-color: var(--warn);
	}
	.k-FILING {
		color: #a5b4fc;
	}
	.sym {
		font-family: var(--mono);
		padding: 0 6px;
		font-size: 11px;
	}
	.rate {
		font-size: 10px;
		padding: 0 6px;
	}
	.small-text {
		font-size: 11px;
	}
	.src {
		margin-left: auto;
	}
	a {
		color: var(--text);
	}
	a:hover {
		color: var(--accent);
	}
	.ai {
		margin: 3px 0 0;
		font-size: 12px;
		color: var(--muted);
		line-height: 1.35;
	}
</style>

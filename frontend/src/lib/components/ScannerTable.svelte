<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import { subscribe } from '$lib/stream.svelte';
	import { session } from '$lib/session.svelte';
	import { beep } from '$lib/indicators';
	import { compact, pct, price, timeAgo, safeUrl } from '$lib/format';
	import { ratings } from '$lib/ratings.svelte';
	import RatingBadge from './RatingBadge.svelte';
	import type { Preset, ScanResponse, ScanRow } from '$lib/types';

	let { onselect, selected = '' }: { onselect: (s: string) => void; selected?: string } = $props();

	let presets = $state<Preset[]>([]);
	let preset = $state(readPreset());
	let data = $state<ScanResponse | null>(null);
	let error = $state('');
	let seen = new Set<string>();
	let firstLoad = true;

	function readPreset() {
		try {
			return localStorage.getItem('md.preset') ?? 'MOMENTUM';
		} catch {
			return 'MOMENTUM';
		}
	}

	async function load() {
		try {
			const r = await api.get<ScanResponse>(`/api/scanner?preset=${preset}&limit=60`);
			const fresh = r.rows.filter((x) => !seen.has(x.c.symbol));
			if (!firstLoad && fresh.length && session.settings?.soundAlerts) {
				beep(fresh.some((x) => x.recommended) ? 1318 : 880);
			}
			r.rows.forEach((x) => seen.add(x.c.symbol));
			firstLoad = false;
			data = r;
			error = '';
		} catch (e) {
			error = errorText(e);
		}
	}

	function choose(id: string) {
		preset = id;
		seen = new Set();
		firstLoad = true;
		try {
			localStorage.setItem('md.preset', id);
		} catch {
			/* ignore */
		}
		load();
	}

	onMount(() => {
		api.get<Preset[]>('/api/scanner/presets').then((p) => (presets = p));
		load();
		const off = subscribe('/topic/scanner', () => load());
		const timer = setInterval(load, 30000);
		return () => {
			off();
			clearInterval(timer);
		};
	});

	const pillarNames: [keyof ScanRow['pillars'], string][] = [
		['price', 'Price in range'],
		['change', 'Up enough on the day'],
		['relVolume', 'Relative volume'],
		['lowFloat', 'Low float'],
		['news', 'News catalyst (24h)']
	];
	const currentPreset = $derived(presets.find((p) => p.id === preset));
</script>

<section class="panel scanner">
	<div class="panel-head">
		<div class="tabs">
			{#each presets as p}
				<button class="small" class:active={p.id === preset} onclick={() => choose(p.id)} title={p.description}>
					{p.label}
				</button>
			{/each}
		</div>
		<span class="muted small-text">
			{#if data?.updatedAt}updated {timeAgo(data.updatedAt)} ago · {data.universe} scanned{/if}
		</span>
	</div>
	{#if currentPreset}<div class="muted desc">{currentPreset.description}</div>{/if}
	{#if error}<div class="error">{error}</div>{/if}
	{#if data?.error}<div class="notice">{data.error}</div>{/if}
	<div class="scroll table-wrap">
		<table>
			<thead>
				<tr>
					<th title="Momentum criteria met">5P</th>
					<th>Symbol</th>
					<th class="num">Price</th>
					<th class="num">Chg</th>
					<th class="num">Gap</th>
					<th class="num">5m</th>
					<th class="num">Volume</th>
					<th class="num">RVol</th>
					<th class="num" title="Free float (FMP) or shares outstanding (SEC/Finnhub)">Float</th>
					<th>Catalyst</th>
					<th class="num">Score</th>
				</tr>
			</thead>
			<tbody>
				{#each data?.rows ?? [] as r (r.c.symbol)}
					<tr
						class="clickable"
						class:recommended={r.recommended}
						class:selected={r.c.symbol === selected}
						onclick={() => onselect(r.c.symbol)}
					>
						<td>
							<span class="pillars" title={pillarNames.map(([k, n]) => `${r.pillars[k] ? '✓' : '✗'} ${n}`).join('\n')}>
								{#each pillarNames as [k]}<i class:on={r.pillars[k]}></i>{/each}
							</span>
						</td>
						<td class="sym">
							<strong>{r.c.symbol}</strong>
							{#if r.c.nearHighOfDay}<span class="hod" title="Near high of day">HOD</span>{/if}
						</td>
						<td class="num">{price(r.c.price)}</td>
						<td class="num" class:up={r.c.changePct > 0} class:down={r.c.changePct < 0}>{pct(r.c.changePct)}</td>
						<td class="num muted">{pct(r.c.gapPct)}</td>
						<td class="num" class:up={(r.c.change5mPct ?? 0) > 0} class:down={(r.c.change5mPct ?? 0) < 0}>
							{pct(r.c.change5mPct)}
						</td>
						<td class="num">{compact(r.c.volume)}</td>
						<td class="num" class:hot={(r.c.relVolume ?? 0) >= 5}>{r.c.relVolume == null ? '—' : r.c.relVolume.toFixed(1) + 'x'}</td>
						<td class="num" title={r.c.floatSource ?? ''}>{compact(r.c.floatShares)}</td>
						<td class="news">
							{#if r.c.newsTitle}
								{#if r.c.newsId != null && ratings.byNews[r.c.newsId]}<RatingBadge rating={ratings.byNews[r.c.newsId]} compact />{/if}
								<a href={safeUrl(r.c.newsUrl)} target="_blank" rel="noopener noreferrer" title={r.c.newsTitle} onclick={(e) => e.stopPropagation()}>
									<span class="age">{timeAgo(r.c.newsTime)}</span>
									{r.c.newsTitle}
								</a>
							{/if}
						</td>
						<td class="num muted">{r.c.score.toFixed(0)}</td>
					</tr>
				{:else}
					<tr><td colspan="11" class="muted empty">No symbols match this scanner with your criteria right now.</td></tr>
				{/each}
			</tbody>
		</table>
	</div>
</section>

<style>
	.scanner {
		display: flex;
		flex-direction: column;
		min-height: 0;
	}
	.tabs {
		display: flex;
		gap: 4px;
		flex-wrap: wrap;
	}
	.tabs button.active {
		background: var(--accent);
		border-color: var(--accent);
		color: white;
	}
	.desc,
	.small-text {
		font-size: 11px;
	}
	.desc {
		margin: -4px 0 6px;
	}
	.table-wrap {
		max-height: 520px;
	}
	tr.recommended {
		background: var(--highlight);
	}
	tr.selected {
		outline: 1px solid var(--accent);
		outline-offset: -1px;
	}
	.pillars {
		display: inline-flex;
		gap: 2px;
	}
	.pillars i {
		width: 6px;
		height: 12px;
		border-radius: 1px;
		background: var(--border);
	}
	.pillars i.on {
		background: var(--up);
	}
	.sym strong {
		font-family: var(--mono);
	}
	.hod {
		font-size: 9px;
		color: var(--warn);
		margin-left: 4px;
	}
	.hot {
		color: var(--warn);
		font-weight: 600;
	}
	.news {
		max-width: 280px;
		overflow: hidden;
		text-overflow: ellipsis;
	}
	.news a {
		color: var(--text);
	}
	.news a:hover {
		color: var(--accent);
	}
	.age {
		color: var(--warn);
		font-size: 11px;
		margin-right: 4px;
	}
	.empty {
		padding: 20px;
		text-align: center;
		white-space: normal;
	}
</style>

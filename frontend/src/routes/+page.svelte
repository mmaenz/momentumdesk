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
	import Split from '$lib/components/Split.svelte';
	import Pane from '$lib/components/Pane.svelte';
	import { onMount } from 'svelte';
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

	// Window layout: tiles that fill the screen below the header, resized with the handles between them (shares are
	// remembered in this browser), one of them maximized at a time. Narrow screens: one column, natural heights.
	let maximized = $state<string | null>(null);
	/** which side of a split holds the maximized window: that side gets all the room but the other's minimum */
	function force(a: string[], b: string[]): 'a' | 'b' | null {
		if (!maximized) return null;
		return a.includes(maximized) ? 'a' : b.includes(maximized) ? 'b' : null;
	}
	const LEFT = ['scanner', 'catalysts'];
	const TRADE = ['ticket', 'tape'];
	const LISTS = ['watchlist', 'alerts'];
	const LOWER = [...TRADE, ...LISTS];
	const RIGHT = ['chart', ...LOWER];
	const unmax = () => (maximized = null);
	let dashEl = $state<HTMLDivElement | null>(null);
	let top = $state(0);
	let narrow = $state(false);
	let layoutKey = $state(0);

	onMount(() => {
		const mq = window.matchMedia('(max-width: 1100px)');
		const measure = () => {
			narrow = mq.matches;
			if (dashEl) top = Math.max(0, Math.round(dashEl.getBoundingClientRect().top + window.scrollY));
		};
		measure();
		// banners above the dashboard come and go: re-measure when the page above changes
		const ro = new ResizeObserver(measure);
		ro.observe(document.body);
		window.addEventListener('resize', measure);
		mq.addEventListener('change', measure);
		const esc = (e: KeyboardEvent) => {
			if (e.key === 'Escape' && maximized) maximized = null;
		};
		window.addEventListener('keydown', esc);
		return () => {
			ro.disconnect();
			window.removeEventListener('resize', measure);
			mq.removeEventListener('change', measure);
			window.removeEventListener('keydown', esc);
		};
	});

	function resetLayout() {
		try {
			Object.keys(localStorage).filter((k) => k.startsWith('momentumdesk.split.dash.')).forEach((k) => localStorage.removeItem(k));
		} catch {
			/* ignore */
		}
		maximized = null;
		layoutKey++;
	}
</script>

<div class="broker-bar">
	<BrokerToggle />
	{#if !narrow}
		<button class="small ghost reset" onclick={resetLayout} title="Window sizes back to the defaults">Reset layout</button>
	{/if}
</div>

{#snippet scanner()}
	<Pane id="scanner" label="scanner" bind:maximized canMaximize={!narrow}>
		<ScannerTable onselect={pick} selected={symbol} />
	</Pane>
{/snippet}

{#snippet catalysts()}
	<Pane id="catalysts" label="catalysts" bind:maximized canMaximize={!narrow}>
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
			<NewsFeed
				symbol={newsMode === 'symbol' ? symbol : ''}
				onselect={pick}
				height={narrow ? 'clamp(480px, 60vh, 900px)' : 'none'}
			/>
		</section>
	</Pane>
{/snippet}

{#snippet chart()}
	<Pane id="chart" label="chart" bind:maximized canMaximize={!narrow}>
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
				<PriceChart {symbol} {levels} onprice={(p, s) => s === symbol && (lastPrice = p)} />
			{:else}
				<div class="muted empty">Pick a symbol from the scanner or type one above.</div>
			{/if}
		</section>
	</Pane>
{/snippet}

{#snippet ticket()}
	<Pane id="ticket" label="order ticket" bind:maximized canMaximize={!narrow}><OrderTicket {symbol} {lastPrice} bind:levels /></Pane>
{/snippet}
{#snippet tape()}
	<Pane id="tape" label="time & sales" bind:maximized canMaximize={!narrow}><Tape {symbol} /></Pane>
{/snippet}
{#snippet watchlist()}
	<Pane id="watchlist" label="watchlist" bind:maximized canMaximize={!narrow}><Watchlist onselect={pick} current={symbol} /></Pane>
{/snippet}
{#snippet alerts()}
	<Pane id="alerts" label="alerts" bind:maximized canMaximize={!narrow}><AlertsPanel {symbol} {lastPrice} /></Pane>
{/snippet}

{#snippet trading()}
	<Split dir="row" key="dash.trade" initial={0.58} min={150} stacked={narrow} force={force(['ticket'], ['tape'])} ondrag={unmax} a={ticket} b={tape} />
{/snippet}
{#snippet lists()}
	<Split dir="row" key="dash.lists" initial={0.58} min={150} stacked={narrow} force={force(['watchlist'], ['alerts'])} ondrag={unmax} a={watchlist} b={alerts} />
{/snippet}
{#snippet lower()}
	<Split dir="col" key="dash.lower" initial={0.62} min={90} stacked={narrow} force={force(TRADE, LISTS)} ondrag={unmax} a={trading} b={lists} />
{/snippet}
{#snippet left()}
	<Split dir="col" key="dash.left" initial={0.55} min={90} stacked={narrow} force={force(['scanner'], ['catalysts'])} ondrag={unmax} a={scanner} b={catalysts} />
{/snippet}
{#snippet right()}
	<Split dir="col" key="dash.right" initial={0.5} min={90} minB={188} stacked={narrow} force={force(['chart'], LOWER)} ondrag={unmax} a={chart} b={lower} />
{/snippet}

<div
	class="dash"
	class:fill={!narrow}
	class:has-max={maximized !== null}
	bind:this={dashEl}
	style:height={narrow ? null : `calc(100dvh - ${top}px - 10px)`}
>
	{#key layoutKey}
		<Split dir="row" key="dash.cols" initial={0.53} min={260} minB={308} stacked={narrow} force={force(LEFT, RIGHT)} ondrag={unmax} a={left} b={right} />
	{/key}
</div>

<style>
	.broker-bar {
		padding: 10px 16px 0;
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 10px;
	}
	.reset {
		flex-shrink: 0;
	}
	.dash {
		padding: 10px 16px;
		box-sizing: border-box;
		min-height: 0;
	}
	.dash.fill {
		padding-bottom: 0;
		overflow: hidden;
	}

	/* Windows fill their tile (or the screen when maximized): the panel stretches, its list or chart takes the
	   rest and scrolls inside; a panel without a list scrolls as a whole. */
	.fill :global(.pane > section.panel) {
		flex: 1 1 auto;
		min-height: 0;
		display: flex;
		flex-direction: column;
		overflow: auto;
		box-sizing: border-box;
	}
	.fill :global(.pane > section.panel > .scroll),
	.fill :global(.pane > section.panel > .list) {
		flex: 1 1 0;
		min-height: 40px;
		max-height: none;
		height: auto;
		overflow: auto;
	}
	.fill :global(.pane .chart-box) {
		flex: 1 1 0;
		min-height: 0;
	}
	.fill :global(.pane .chart-box .chart) {
		flex: 1 1 0;
		height: auto;
		min-height: 140px;
	}
	/* room for the maximize button in the panel headers */
	:global(.pane > section.panel > .panel-head) {
		padding-right: 26px;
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

</style>

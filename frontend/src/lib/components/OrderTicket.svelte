<script lang="ts">
	import { api, errorText } from '$lib/api';
	import { selectBroker, session } from '$lib/session.svelte';
	import { positionSize } from '$lib/indicators';
	import { money, usd } from '$lib/format';
	import { fx, fromUsd, toUsd, sym } from '$lib/fx.svelte';
	import type { Levels } from '$lib/types';

	let { symbol, lastPrice, levels = $bindable({}) }: { symbol: string; lastPrice: number | null; levels?: Levels } = $props();

	const settings = $derived(session.settings);
	/** the dashboard's global broker toggle; changing it here changes it everywhere */
	const accountBinding = { get: () => session.brokerId, set: (v: number | null) => selectBroker(v) };
	const accountId = $derived(session.brokerId);
	let side = $state<'BUY' | 'SELL'>('BUY');
	let type = $state<'LIMIT' | 'MARKET'>('LIMIT');
	let tif = $state<'DAY' | 'GTC'>('DAY');
	let extendedHours = $state(false);
	let useStop = $state(true);
	let useTarget = $state(true);
	let autoQty = $state(true);
	let entry = $state<number | null>(null);
	let stop = $state<number | null>(null);
	let target = $state<number | null>(null);
	let qty = $state<number>(0);
	let busy = $state(false);
	let message = $state<{ ok: boolean; text: string } | null>(null);
	let filledFor = '';

	const account = $derived(session.brokers.find((b) => b.id === accountId));
	/** Valid US tick: $0.01 from $1, $0.0001 below. entry/stop/target are always USD, rounded to a tick. */
	const round = (v: number) => Number(v.toFixed(v >= 1 ? 2 : 4));
	const roundUsd = (v: number | null) => (v == null || !(v > 0) ? null : round(v));
	/** Inputs show the display currency; typing converts back to USD once. */
	const shown = (v: number | null) => {
		const d = fromUsd(v);
		return d == null ? null : Number(d.toFixed(d >= 1 ? 2 : 4));
	};
	const entryBinding = { get: () => shown(entry), set: (v: number | null) => (entry = roundUsd(toUsd(v))) };
	const stopBinding = { get: () => shown(stop), set: (v: number | null) => (stop = roundUsd(toUsd(v))) };
	const targetBinding = { get: () => shown(target), set: (v: number | null) => (target = roundUsd(toUsd(v))) };
	/** Risk per trade and default stop distance are set in the display currency in the profile. */
	const riskUsd = $derived(toUsd(Number(settings?.riskPerTrade ?? 0)) ?? 0);

	/** Prefill entry/stop/target from the last price once per symbol (and when side flips). */
	function prefill() {
		if (!lastPrice || !settings) return;
		const e = round(lastPrice);
		const dist = toUsd(Number(settings.defaultStopCents)) ?? Number(settings.defaultStopCents);
		const rr = Number(settings.rewardRiskRatio);
		entry = e;
		stop = round(side === 'BUY' ? e - dist : e + dist);
		target = round(side === 'BUY' ? e + dist * rr : e - dist * rr);
	}

	$effect(() => {
		const key = `${symbol}:${side}`;
		if (lastPrice && key !== filledFor) {
			filledFor = key;
			prefill();
		}
	});

	$effect(() => {
		if (autoQty && entry && stop && settings) qty = positionSize(riskUsd, entry, stop);
	});

	$effect(() => {
		levels = { entry: type === 'LIMIT' ? entry : null, stop: useStop ? stop : null, target: useTarget ? target : null };
	});

	const risk = $derived(entry && stop && qty ? Math.abs(entry - stop) * qty : null);
	const reward = $derived(entry && target && qty ? Math.abs(target - entry) * qty : null);

	async function send(s: 'BUY' | 'SELL' = side) {
		if (!account || !symbol) return;
		if (s !== side) {
			side = s;
			filledFor = `${symbol}:${s}`;
			prefill();
		}
		if (!account.paper && !confirm(`LIVE ${s} ${qty} ${symbol} on ${account.label}. Send real order?`)) return;
		busy = true;
		message = null;
		try {
			const r = await api.post<{ brokerOrderId: string; status: string; message: string }>(`/api/brokers/${account.id}/orders`, {
				symbol,
				side: s,
				qty,
				type,
				limitPrice: type === 'LIMIT' ? entry : null,
				stopLoss: useStop ? stop : null,
				takeProfit: useTarget ? target : null,
				timeInForce: tif,
				extendedHours
			});
			message = { ok: true, text: `${r.message} (${r.status ?? 'submitted'})` };
		} catch (e) {
			message = { ok: false, text: errorText(e) };
		} finally {
			busy = false;
		}
	}

	async function flatten() {
		if (!account || !symbol) return;
		if (!account.paper && !confirm(`Close LIVE position in ${symbol} at market?`)) return;
		busy = true;
		try {
			const r = await api.del<{ message: string }>(`/api/brokers/${account.id}/positions/${symbol}`);
			message = { ok: true, text: r?.message ?? 'Close order sent' };
		} catch (e) {
			message = { ok: false, text: errorText(e) };
		} finally {
			busy = false;
		}
	}

	function onKey(e: KeyboardEvent) {
		if (!settings?.hotkeysEnabled || !e.shiftKey || busy) return;
		const t = e.target as HTMLElement;
		if (['INPUT', 'TEXTAREA', 'SELECT'].includes(t?.tagName)) return;
		const k = e.key.toUpperCase();
		if (k === 'B') {
			e.preventDefault();
			send('BUY');
		} else if (k === 'S') {
			e.preventDefault();
			send('SELL');
		} else if (k === 'F') {
			e.preventDefault();
			flatten();
		}
	}
</script>

<svelte:window onkeydown={onKey} />

<section class="panel ticket">
	<div class="panel-head">
		<h3>Order · {symbol || '—'}</h3>
		{#if account}<span class="badge" class:paper={account.paper} class:live={!account.paper}>{account.paper ? 'PAPER' : 'LIVE'}</span>{/if}
	</div>

	{#if !session.brokers.length}
		<p class="muted">No broker connected. <a href="/profile">Add Alpaca or IBKR</a> in your profile.</p>
	{:else}
		<div class="form">
			<label>
				Account
				<select bind:value={accountBinding.get, accountBinding.set}>
					{#each session.brokers as b}<option value={b.id}>{b.label} ({b.type}{b.paper ? ', paper' : ''})</option>{/each}
				</select>
			</label>
			<div class="seg">
				<button class:on-buy={side === 'BUY'} onclick={() => (side = 'BUY')}>Long</button>
				<button class:on-sell={side === 'SELL'} onclick={() => (side = 'SELL')}>Short</button>
			</div>
			<div class="two">
				<label>Type
					<select bind:value={type}><option>LIMIT</option><option>MARKET</option></select>
				</label>
				<label>TIF
					<select bind:value={tif}><option>DAY</option><option>GTC</option></select>
				</label>
			</div>
			<div class="three">
				<label>Entry {sym()} <input type="number" step="0.01" bind:value={entryBinding.get, entryBinding.set} disabled={type === 'MARKET'} /></label>
				<label><span><input type="checkbox" bind:checked={useStop} /> Stop loss {sym()}</span>
					<input type="number" step="0.01" bind:value={stopBinding.get, stopBinding.set} disabled={!useStop} />
				</label>
				<label><span><input type="checkbox" bind:checked={useTarget} /> Take profit {sym()}</span>
					<input type="number" step="0.01" bind:value={targetBinding.get, targetBinding.set} disabled={!useTarget} />
				</label>
			</div>
			<div class="two">
				<label><span><input type="checkbox" bind:checked={autoQty} /> Size from risk ({money(riskUsd)})</span>
					<input type="number" min="1" step="1" bind:value={qty} disabled={autoQty} />
				</label>
				<label class="check ext"><input type="checkbox" bind:checked={extendedHours} /> Pre/after-hours</label>
			</div>
			<div class="muted rr">
				Risk {money(risk)} · Reward {money(reward)}
				{#if risk && reward}· R:R {(reward / risk).toFixed(2)}{/if}
				· Position {money(entry && qty ? entry * qty : null)}
			</div>
			{#if fx.currency !== 'USD'}
				<div class="muted usd" title="US stocks are traded in USD. Your inputs are converted at the ECB rate of {fx.rateDate} and rounded to the exchange tick.">
					Sent in USD: {type === 'LIMIT' ? `entry ${usd(entry)}` : 'market'}{useStop && stop ? ` · stop ${usd(stop)}` : ''}{useTarget && target ? ` · target ${usd(target)}` : ''}
				</div>
			{/if}
			<div class="actions">
				<button class="buy" disabled={busy || !symbol || qty <= 0} onclick={() => send('BUY')}>Buy {qty || ''}</button>
				<button class="sell" disabled={busy || !symbol || qty <= 0} onclick={() => send('SELL')}>Short {qty || ''}</button>
				<button disabled={busy || !symbol} onclick={flatten} title="Close the whole position at market">Flatten</button>
				<button class="ghost" onclick={prefill} title="Reset entry/stop/target to the last price">↺</button>
			</div>
			{#if settings?.hotkeysEnabled}
				<div class="muted hint">Hotkeys: Shift+B buy · Shift+S short · Shift+F flatten</div>
			{/if}
			{#if message}<div class={message.ok ? 'ok' : 'error'}>{message.text}</div>{/if}
		</div>
	{/if}
</section>

<style>
	.usd {
		font-size: 11px;
	}
	.form {
		display: grid;
		gap: 8px;
	}
	.two {
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: 8px;
		align-items: end;
	}
	.three {
		display: grid;
		grid-template-columns: repeat(3, 1fr);
		gap: 8px;
	}
	.seg {
		display: grid;
		grid-template-columns: 1fr 1fr;
	}
	.seg button:first-child {
		border-radius: 4px 0 0 4px;
	}
	.seg button:last-child {
		border-radius: 0 4px 4px 0;
	}
	.on-buy {
		background: #15803d;
		color: white;
	}
	.on-sell {
		background: #b91c1c;
		color: white;
	}
	.actions {
		display: grid;
		grid-template-columns: 1fr 1fr auto auto;
		gap: 6px;
	}
	.rr,
	.hint {
		font-size: 11px;
	}
	.ext {
		padding-bottom: 8px;
	}
	label span {
		display: flex;
		align-items: center;
		gap: 4px;
	}
</style>

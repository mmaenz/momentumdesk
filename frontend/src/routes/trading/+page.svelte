<script lang="ts">
	import { goto } from '$app/navigation';
	import { api, errorText } from '$lib/api';
	import { selectBroker, selectSymbol, session } from '$lib/session.svelte';
	import { accountMoney, money, nyTime, price } from '$lib/format';
	import type { AccountInfo, BrokerOrder, OrderRecord, Position } from '$lib/types';

	/** follows the dashboard's global broker toggle */
	const accountId = $derived(session.brokerId);
	let info = $state<AccountInfo | null>(null);
	let positions = $state<Position[]>([]);
	let orders = $state<BrokerOrder[]>([]);
	let history = $state<OrderRecord[]>([]);
	let error = $state('');
	let message = $state('');

	const account = $derived(session.brokers.find((b) => b.id === accountId));

	async function refresh() {
		if (!accountId) return;
		const id = accountId;
		const results = await Promise.allSettled([
			api.get<AccountInfo>(`/api/brokers/${id}/account`),
			api.get<Position[]>(`/api/brokers/${id}/positions`),
			api.get<BrokerOrder[]>(`/api/brokers/${id}/orders`)
		]);
		const failed = results.find((r) => r.status === 'rejected') as PromiseRejectedResult | undefined;
		error = failed ? errorText(failed.reason) : '';
		if (results[0].status === 'fulfilled') info = results[0].value;
		if (results[1].status === 'fulfilled') positions = results[1].value;
		if (results[2].status === 'fulfilled') orders = results[2].value;
		history = await api.get<OrderRecord[]>('/api/brokers/history?limit=100').catch(() => history);
	}

	$effect(() => {
		accountId;
		info = null;
		positions = [];
		orders = [];
		refresh();
		const t = setInterval(refresh, 5000);
		return () => clearInterval(t);
	});

	async function cancel(o: BrokerOrder) {
		try {
			await api.del(`/api/brokers/${accountId}/orders/${o.id}`);
			message = `Cancel sent for ${o.symbol}`;
			refresh();
		} catch (e) {
			error = errorText(e);
		}
	}

	async function close(p: Position) {
		if (!account?.paper && !confirm(`Close LIVE position ${p.qty} ${p.symbol} at market?`)) return;
		try {
			await api.del(`/api/brokers/${accountId}/positions/${p.symbol}`);
			message = `Close order sent for ${p.symbol}`;
			refresh();
		} catch (e) {
			error = errorText(e);
		}
	}

	async function journal(p: Position) {
		await api.post('/api/journal', {
			symbol: p.symbol,
			side: Number(p.qty) >= 0 ? 'LONG' : 'SHORT',
			qty: Math.abs(Number(p.qty)),
			entryPrice: Number(p.avgPrice),
			entryTime: new Date().toISOString(),
			setup: null,
			notes: `Added from ${account?.label}`
		});
		message = `${p.symbol} added to journal`;
	}

	const totalPnl = $derived(positions.reduce((s, p) => s + Number(p.unrealizedPnl ?? 0), 0));
</script>

<div class="page">
	{#if !session.brokers.length}
		<section class="panel">
			<h2>No broker connected</h2>
			<p class="muted">Add an Alpaca (paper or live) or Interactive Brokers account in <a href="/profile">Profile</a>.</p>
		</section>
	{:else}
		<section class="panel">
			<div class="panel-head">
				<div class="row">
					<select bind:value={() => session.brokerId, selectBroker}>
						{#each session.brokers as b}<option value={b.id}>{b.label} ({b.type})</option>{/each}
					</select>
					{#if account}<span class="badge" class:paper={account.paper} class:live={!account.paper}>{account.paper ? 'PAPER' : 'LIVE'}</span>{/if}
				</div>
				<button class="small" onclick={refresh}>Refresh</button>
			</div>
			{#if error}<div class="error">{error}</div>{/if}
			{#if message}<div class="ok">{message}</div>{/if}
			{#if info}
				<div class="tiles">
					<div><span class="muted">Equity</span><strong>{accountMoney(info.equity, info.currency)}</strong></div>
					<div><span class="muted">Cash</span><strong>{accountMoney(info.cash, info.currency)}</strong></div>
					<div><span class="muted">Buying power</span><strong>{accountMoney(info.buyingPower, info.currency)}</strong></div>
					<div>
						<span class="muted">Open P&amp;L</span>
						<strong class:up={totalPnl > 0} class:down={totalPnl < 0}>{money(totalPnl)}</strong>
					</div>
					<div><span class="muted">Account</span><strong class="mono">{info.accountId ?? '—'}</strong></div>
				</div>
			{/if}
		</section>

		<section class="panel scroll">
			<h3>Positions</h3>
			<table>
				<thead><tr><th>Symbol</th><th class="num">Qty</th><th class="num">Avg</th><th class="num">Last</th><th class="num">Value</th><th class="num">P&amp;L</th><th></th></tr></thead>
				<tbody>
					{#each positions as p}
						<tr>
							<td><button class="ghost small mono" onclick={() => (selectSymbol(p.symbol), goto('/'))}>{p.symbol}</button></td>
							<td class="num">{p.qty}</td>
							<td class="num">{price(Number(p.avgPrice))}</td>
							<td class="num">{price(Number(p.marketPrice))}</td>
							<td class="num">{money(p.marketValue)}</td>
							<td class="num" class:up={Number(p.unrealizedPnl) > 0} class:down={Number(p.unrealizedPnl) < 0}>{money(p.unrealizedPnl)}</td>
							<td class="num">
								<button class="small" onclick={() => journal(p)}>Journal</button>
								<button class="small sell" onclick={() => close(p)}>Close</button>
							</td>
						</tr>
					{:else}<tr><td colspan="7" class="muted">Flat</td></tr>{/each}
				</tbody>
			</table>
		</section>

		<section class="panel scroll">
			<h3>Open orders</h3>
			<table>
				<thead><tr><th>Symbol</th><th>Side</th><th class="num">Qty</th><th>Type</th><th class="num">Limit</th><th class="num">Stop</th><th>Status</th><th>Leg</th><th></th></tr></thead>
				<tbody>
					{#each orders as o}
						<tr>
							<td class="mono">{o.symbol}</td>
							<td class:up={o.side?.toLowerCase() === 'buy'} class:down={o.side?.toLowerCase() === 'sell'}>{o.side}</td>
							<td class="num">{o.qty}</td>
							<td>{o.type}</td>
							<td class="num">{price(o.limitPrice)}</td>
							<td class="num">{price(o.stopPrice)}</td>
							<td>{o.status}</td>
							<td class="muted">{o.parentId ? 'exit' : 'entry'}</td>
							<td class="num"><button class="small" onclick={() => cancel(o)}>Cancel</button></td>
						</tr>
					{:else}<tr><td colspan="9" class="muted">None</td></tr>{/each}
				</tbody>
			</table>
		</section>
	{/if}

	<section class="panel scroll">
		<h3>Orders sent from MomentumDesk</h3>
		<table>
			<thead><tr><th>Time (NY)</th><th>Symbol</th><th>Side</th><th class="num">Qty</th><th>Type</th><th class="num">Entry</th><th class="num">Stop</th><th class="num">Target</th><th>Status</th><th>Message</th></tr></thead>
			<tbody>
				{#each history as h}
					<tr>
						<td>{new Date(h.createdAt).toLocaleDateString()} {nyTime(h.createdAt, true)}</td>
						<td class="mono">{h.symbol}</td>
						<td>{h.side}</td>
						<td class="num">{h.qty}</td>
						<td>{h.orderType}</td>
						<td class="num">{price(h.limitPrice)}</td>
						<td class="num">{price(h.stopLoss)}</td>
						<td class="num">{price(h.takeProfit)}</td>
						<td class:down={h.status === 'REJECTED'}>{h.status}</td>
						<td class="msg" title={h.message ?? ''}>{h.message ?? ''}</td>
					</tr>
				{:else}<tr><td colspan="10" class="muted">No orders yet</td></tr>{/each}
			</tbody>
		</table>
	</section>
</div>

<style>
	.tiles {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
		gap: 10px;
	}
	.tiles div {
		display: grid;
		gap: 2px;
		background: var(--panel-2);
		padding: 10px;
		border-radius: 4px;
	}
	.tiles strong {
		font-size: 16px;
	}
	.msg {
		max-width: 320px;
		overflow: hidden;
		text-overflow: ellipsis;
	}
</style>

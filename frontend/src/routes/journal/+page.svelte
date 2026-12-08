<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import { amount, plainPrice, usd } from '$lib/format';
	import { fx, SYMBOL } from '$lib/fx.svelte';
	import EquityChart from '$lib/components/EquityChart.svelte';
	import JournalCalendar from '$lib/components/JournalCalendar.svelte';
	import TaxExport from '$lib/components/TaxExport.svelte';
	import { loadSession } from '$lib/session.svelte';
	import type { JournalEntry, JournalStats } from '$lib/types';

	const SETUPS = ['Bull flag', 'Micro pullback', 'Flat top breakout', 'First pullback', 'ABCD', 'VWAP reclaim', 'Gap and go', 'Other'];

	let entries = $state<JournalEntry[]>([]);
	let stats = $state<JournalStats | null>(null);
	let error = $state('');
	let editing = $state<Partial<JournalEntry> | null>(null);

	const local = (iso: string | null | undefined) => {
		if (!iso) return '';
		const d = new Date(iso);
		return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
	};

	async function load() {
		[entries, stats] = await Promise.all([
			api.get<JournalEntry[]>('/api/journal'),
			api.get<JournalStats>('/api/journal/stats')
		]);
	}
	onMount(() => {
		load();
		loadSession();
	});

	function startNew() {
		editing = { side: 'LONG', qty: 100, entryTime: new Date().toISOString(), setup: SETUPS[0], fees: 0, currency: fx.currency };
	}

	/** Edit form shows the converted values (the server keeps unchanged fields' exact USD). */
	function startEdit(e: JournalEntry) {
		editing = { ...e, entryPrice: e.entryPriceConverted, exitPrice: e.exitPriceConverted, fees: e.feesConverted ?? 0 };
	}
	const cs = $derived(SYMBOL[editing?.currency ?? fx.currency] ?? '$');

	async function save(e: SubmitEvent) {
		e.preventDefault();
		if (!editing) return;
		const form = new FormData(e.currentTarget as HTMLFormElement);
		const num = (k: string) => (form.get(k) ? Number(form.get(k)) : null);
		const time = (k: string) => (form.get(k) ? new Date(String(form.get(k))).toISOString() : null);
		const body = {
			symbol: String(form.get('symbol')).toUpperCase(),
			side: form.get('side'),
			qty: num('qty'),
			entryPrice: num('entryPrice'),
			exitPrice: num('exitPrice'),
			entryTime: time('entryTime'),
			exitTime: time('exitTime'),
			setup: form.get('setup') || null,
			notes: form.get('notes') || null,
			fees: num('fees') ?? 0,
			// prices are typed in the currency they are shown in; the server converts each leg at its date's ECB rate
			currency: editing.currency ?? fx.currency
		};
		try {
			if (editing.id) await api.put(`/api/journal/${editing.id}`, body);
			else await api.post('/api/journal', body);
			editing = null;
			error = '';
			load();
		} catch (err) {
			error = errorText(err);
		}
	}

	async function remove(id: number) {
		if (!confirm('Delete this journal entry?')) return;
		await api.del(`/api/journal/${id}`);
		load();
	}
</script>

<div class="page">
	{#if stats}
		<section class="panel">
			<div class="panel-head">
				<h2>Trade journal</h2>
				<button class="primary" onclick={startNew}>+ New trade</button>
			</div>
			{#if stats.conversionError}<p class="notice">{stats.conversionError}. Amounts are shown in USD.</p>{/if}
			<div class="tiles">
				<div><span class="muted">Net P&amp;L</span><strong class:up={stats.totalPnl > 0} class:down={stats.totalPnl < 0}>{amount(stats.totalPnl, stats.currency)}</strong></div>
				<div><span class="muted">Win rate</span><strong>{stats.winRate == null ? '—' : stats.winRate + '%'}</strong></div>
				<div><span class="muted">Trades</span><strong>{stats.closed} closed / {stats.trades}</strong></div>
				<div><span class="muted">Avg win / loss</span><strong><span class="up">{amount(stats.avgWin, stats.currency)}</span> / <span class="down">{amount(stats.avgLoss, stats.currency)}</span></strong></div>
				<div><span class="muted">Profit factor</span><strong>{stats.profitFactor ?? '—'}</strong></div>
				<div><span class="muted">Best / worst</span><strong><span class="up">{amount(stats.largestWin, stats.currency)}</span> / <span class="down">{amount(stats.largestLoss, stats.currency)}</span></strong></div>
			</div>
		</section>
	{/if}

	<section class="panel">
		<h3>Equity curve</h3>
		{#if entries.some((e) => e.pnl != null)}
			<EquityChart {entries} />
		{:else}
			<p class="muted">Close a trade (add an exit price) to see your equity curve.</p>
		{/if}
	</section>

	<JournalCalendar {entries} onedit={startEdit} />

	{#if editing}
		<section class="panel">
			<h3>{editing.id ? 'Edit trade' : 'New trade'}</h3>
			<form class="grid-form" onsubmit={save}>
				<label>Symbol <input name="symbol" value={editing.symbol ?? ''} required maxlength="10" /></label>
				<label>Side
					<select name="side" value={editing.side}><option>LONG</option><option>SHORT</option></select>
				</label>
				<label>Shares <input name="qty" type="number" min="1" value={editing.qty} required /></label>
				<label>Entry price ({cs}) <input name="entryPrice" type="number" step="0.0001" value={editing.entryPrice ?? ''} required /></label>
				<label>Exit price ({cs}) <input name="exitPrice" type="number" step="0.0001" value={editing.exitPrice ?? ''} /></label>
				<label>Entry time <input name="entryTime" type="datetime-local" value={local(editing.entryTime)} required /></label>
				<label>Exit time <input name="exitTime" type="datetime-local" value={local(editing.exitTime)} /></label>
				<label>Fees / commissions ({cs}) <input name="fees" type="number" step="0.01" min="0" value={editing.fees ?? 0} /></label>
				<label>Setup
					<select name="setup" value={editing.setup ?? ''}>
						<option value="">—</option>
						{#each SETUPS as s}<option>{s}</option>{/each}
					</select>
				</label>
				<label class="wide">Notes <textarea name="notes" rows="3">{editing.notes ?? ''}</textarea></label>
				<div class="row wide">
					<button class="primary">Save</button>
					<button type="button" onclick={() => (editing = null)}>Cancel</button>
					{#if error}<span class="error">{error}</span>{/if}
				</div>
			</form>
		</section>
	{/if}

	<TaxExport onimported={load} />

	<section class="panel scroll">
		<table>
			<thead><tr><th>Date</th><th>Symbol</th><th>Side</th><th class="num">Shares</th><th class="num">Entry</th><th class="num">Exit</th><th class="num">Fees</th><th class="num">P&amp;L</th><th>Setup</th><th>Notes</th><th></th></tr></thead>
			<tbody>
				{#each entries as e (e.id)}
					<tr>
						<td>{new Date(e.entryTime).toLocaleString()}</td>
						<td class="mono">{e.symbol}{#if e.source}<span class="src" title="Imported from {e.source}">⇣</span>{/if}</td>
						<td>{e.side}</td>
						<td class="num">{e.qty}</td>
						<td class="num" title="{usd(e.entryPrice)} as traded">{plainPrice(e.entryPriceConverted)}</td>
						<td class="num" title={e.exitPrice == null ? '' : `${usd(e.exitPrice)} as traded`}>{e.exitPrice == null ? 'open' : plainPrice(e.exitPriceConverted)}</td>
						<td class="num">{Number(e.fees) ? amount(e.feesConverted, e.currency) : ''}</td>
						<td class="num" class:up={Number(e.pnl) > 0} class:down={Number(e.pnl) < 0} title="{usd(e.pnl)} in USD">{amount(e.pnlConverted, e.currency)}</td>
						<td>{e.setup ?? ''}</td>
						<td class="notes" title={e.notes ?? ''}>{e.notes ?? ''}</td>
						<td class="num">
							<button class="small" onclick={() => startEdit(e)}>Edit</button>
							<button class="small ghost" onclick={() => remove(e.id)} aria-label="Delete">✕</button>
						</td>
					</tr>
				{:else}<tr><td colspan="11" class="muted">No trades logged yet.</td></tr>{/each}
			</tbody>
		</table>
	</section>
</div>

<style>
	.tiles {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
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
	.wide {
		grid-column: 1 / -1;
	}
	.src {
		margin-left: 4px;
		color: var(--muted, #888);
	}
	.notes {
		max-width: 260px;
		overflow: hidden;
		text-overflow: ellipsis;
	}
</style>

<script lang="ts">
	import { onMount } from 'svelte';
	import { api, download, errorText } from '$lib/api';
	import { session } from '$lib/session.svelte';
	import type { ImportResult, TaxReport } from '$lib/types';

	let { onimported }: { onimported: () => void } = $props();

	let years = $state<number[]>([new Date().getFullYear()]);
	let year = $state(new Date().getFullYear());
	let currency = $state<'USD' | 'EUR'>(session.settings?.currency ?? 'EUR');
	/** paper (simulated) accounts are left out of the tax report unless chosen */
	let includePaper = $state(false);
	const query = $derived(`currency=${currency}&paper=${includePaper}`);
	let report = $state<TaxReport | null>(null);
	let error = $state('');
	let busy = $state('');

	let importAccount = $state<number | null>(null);
	let importMsg = $state<{ ok: boolean; text: string } | null>(null);
	const alpacaAccounts = $derived(session.brokers.filter((b) => b.type === 'ALPACA'));

	const fmt = (v: number | null | undefined, signed = false) => {
		if (v == null) return '—';
		const s = Number(v).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
		return signed && v > 0 ? '+' + s : s;
	};

	onMount(async () => {
		try {
			years = await api.get<number[]>('/api/reports/tax/years');
			year = years[0];
		} catch {
			/* keep current year */
		}
		preview();
	});

	async function preview() {
		error = '';
		try {
			report = await api.get<TaxReport>(`/api/reports/tax/${year}?${query}`);
		} catch (err) {
			report = null;
			error = errorText(err);
		}
	}

	async function get(kind: 'pdf' | 'trades.csv' | 'summary.csv') {
		busy = kind;
		error = '';
		try {
			await download(`/api/reports/tax/${year}/${kind}?${query}`, `tax-${year}.${kind.endsWith('pdf') ? 'pdf' : 'csv'}`);
		} catch (err) {
			error = errorText(err);
		} finally {
			busy = '';
		}
	}

	async function runImport() {
		const id = importAccount ?? alpacaAccounts[0]?.id;
		if (!id) return;
		busy = 'import';
		importMsg = null;
		try {
			const r = await api.post<ImportResult>(`/api/journal/import/${id}`);
			importMsg = {
				ok: true,
				text: `${r.fills} fills read: ${r.added} trades added, ${r.updated} updated, ${r.removed} removed` +
					(r.openPositions ? `, ${r.openPositions} open lot(s) not yet closed` : '') +
					(r.skippedFractional ? `, ${r.skippedFractional} fractional skipped` : '')
			};
			onimported();
			years = await api.get<number[]>('/api/reports/tax/years');
			preview();
		} catch (err) {
			importMsg = { ok: false, text: errorText(err) };
		} finally {
			busy = '';
		}
	}
</script>

<section class="panel">
	<div class="panel-head">
		<h2>Tax report &amp; export</h2>
		<div class="row">
			<label class="inline">Year
				<select bind:value={year} onchange={preview}>{#each years as y}<option value={y}>{y}</option>{/each}</select>
			</label>
			<label class="inline">Currency
				<select bind:value={currency} onchange={preview}>
					<option value="USD">USD</option>
					<option value="EUR">EUR (ECB rate per trade date)</option>
				</select>
			</label>
			<label class="inline" title="Trades imported from paper (simulated) broker accounts are not taxable">
				<input type="checkbox" bind:checked={includePaper} onchange={preview} /> Include paper trading
			</label>
		</div>
	</div>

	{#if report}
		{@const s = report.summary}
		<div class="tiles">
			<div><span class="muted">Net result {report.year}</span><strong class:up={s.net > 0} class:down={s.net < 0}>{fmt(s.net, true)} {report.currency}</strong></div>
			<div><span class="muted">Gains</span><strong class="up">{fmt(s.gains)}</strong></div>
			<div><span class="muted">Losses</span><strong class="down">{fmt(s.lossesTotal)}</strong></div>
			<div><span class="muted">Closed trades</span><strong>{s.trades} <small class="muted">({s.wins} won / {s.losses} lost)</small></strong></div>
			<div><span class="muted">Proceeds / cost</span><strong>{fmt(s.proceeds)} / {fmt(s.cost)}</strong></div>
			<div><span class="muted">Fees</span><strong>{fmt(s.fees)}</strong></div>
		</div>
		{#if report.openTrades > 0}<p class="muted">{report.openTrades} open trade(s) are not included until they are closed.</p>{/if}
		{#if report.paperTrades > 0}
			<p class={report.paperIncluded ? 'warn' : 'muted'}>
				{#if report.paperIncluded}
					⚠ Includes {report.paperTrades} paper (simulated) trade(s), marked "(paper)": they are not taxable.
				{:else}
					{report.paperTrades} paper (simulated) trade(s) closed in {report.year} are left out of the report and exports.
				{/if}
			</p>
		{/if}
	{/if}
	{#if error}<p class="error">{error}</p>{/if}

	<div class="row spaced">
		<button class="primary" onclick={() => get('pdf')} disabled={!!busy}>{busy === 'pdf' ? 'Creating…' : '⬇ PDF report'}</button>
		<button onclick={() => get('trades.csv')} disabled={!!busy}>⬇ Trades CSV</button>
		<button onclick={() => get('summary.csv')} disabled={!!busy}>⬇ Summary CSV</button>
		<span class="muted small" title="Columns are separated by ;">CSV: {currency === 'EUR' ? 'decimal comma (12,50)' : 'decimal point (12.50)'}, ; separated.</span>
		<span class="muted small">Trades are counted in the year they were closed. Not tax advice; compare with your broker's annual statement.</span>
	</div>

	<div class="import">
		<h3>Import trades from your broker</h3>
		{#if alpacaAccounts.length}
			<p class="muted">
				Reads the complete execution history and records every closed position as a trade (FIFO). Safe to repeat:
				setup, notes and fees you added are kept.
			</p>
			<div class="row">
				<select bind:value={importAccount}>
					{#each alpacaAccounts as b, i}<option value={b.id} selected={i === 0}>{b.label}</option>{/each}
				</select>
				<button onclick={runImport} disabled={!!busy}>{busy === 'import' ? 'Importing…' : 'Import from Alpaca'}</button>
				{#if importMsg}<span class={importMsg.ok ? 'ok' : 'error'}>{importMsg.text}</span>{/if}
			</div>
		{:else}
			<p class="muted">Add an Alpaca connection under Profile to import trades automatically. Interactive Brokers only
				exposes the last 7 days through its API, so add IBKR trades by hand or use IBKR's own annual reports.</p>
		{/if}
	</div>
</section>

<style>
	.tiles {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
		gap: 10px;
		margin-top: 8px;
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
	.inline {
		display: flex;
		align-items: center;
		gap: 6px;
	}
	.spaced {
		margin-top: 12px;
		flex-wrap: wrap;
	}
	.small {
		font-size: 12px;
	}
	.warn {
		color: var(--warn);
	}
	.import {
		margin-top: 16px;
		border-top: 1px solid var(--border);
		padding-top: 12px;
	}
</style>

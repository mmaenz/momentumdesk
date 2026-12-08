<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';

	interface RecorderView {
		timeframe: string;
		retentionHours: number;
		timeframes: string[];
		minHours: number;
		maxHours: number;
		recording: number;
		symbols: number;
		bars: number;
		oldest: string | null;
	}

	let view = $state<RecorderView | null>(null);
	let timeframe = $state('5Min');
	let hours = $state(100);
	let msg = $state<{ ok: boolean; text: string } | null>(null);
	let busy = $state(false);

	const label: Record<string, string> = { '1Min': '1 minute', '5Min': '5 minutes', '15Min': '15 minutes' };

	function show(v: RecorderView) {
		view = v;
		timeframe = v.timeframe;
		hours = v.retentionHours;
	}

	onMount(() => {
		api.get<RecorderView>('/api/admin/recorder').then(show).catch((e) => (msg = { ok: false, text: errorText(e) }));
	});

	async function save(e: SubmitEvent) {
		e.preventDefault();
		if (!view) return;
		const changedTf = timeframe !== view.timeframe;
		busy = true;
		try {
			show(await api.put<RecorderView>('/api/admin/recorder', { timeframe, retentionHours: Number(hours) }));
			msg = {
				ok: true,
				text: changedTf
					? 'Saved. Running recordings are fetched again in the new timeframe; bars in the old one stay until they expire.'
					: 'Saved.'
			};
		} catch (err) {
			msg = { ok: false, text: errorText(err) };
		} finally {
			busy = false;
		}
	}

	const days = $derived(hours >= 24 ? ` (${(hours / 24).toFixed(hours % 24 ? 1 : 0)} days)` : '');
</script>

<section class="panel">
	<h2>Price recording <span class="badge">admin</span></h2>
	<p class="muted">
		When a press release or Alpaca news item is rated neutral or better, the prices of its symbols are recorded from 2
		hours before it to 96 hours after it, for every user and also while nobody is signed in, so charts can be scrolled
		back over what happened. Stored bars are deleted automatically after the expiry; 100 hours keeps a whole recording
		visible until it ends.
	</p>
	{#if view}
		<form class="form" onsubmit={save}>
			<label>
				Timeframe of the stored bars
				<select bind:value={timeframe}>
					{#each view.timeframes as t}<option value={t}>{label[t] ?? t}</option>{/each}
				</select>
			</label>
			<label>
				Expiry (hours){days}
				<input type="number" min={view.minHours} max={view.maxHours} step="1" bind:value={hours} required />
			</label>
			<div class="row spaced">
				<button class="primary" disabled={busy}>Save</button>
				{#if msg}<span class={msg.ok ? 'ok' : 'error'}>{msg.text}</span>{/if}
			</div>
		</form>
		<p class="muted stats">
			{view.recording} symbol{view.recording === 1 ? '' : 's'} recording now · {view.bars.toLocaleString()} bars of
			{view.symbols} symbol{view.symbols === 1 ? '' : 's'} stored in {label[view.timeframe] ?? view.timeframe}
			{#if view.oldest}· oldest {new Date(view.oldest).toLocaleString()}{/if}
		</p>
		<p class="muted stats">
			Charts show the recorded bars before the broker's own data, on the stored timeframe and larger ones (5m bars also
			on 15m and 1h).
		</p>
	{:else if msg}
		<div class="error">{msg.text}</div>
	{/if}
</section>

<style>
	.form {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
		gap: 12px;
		align-items: end;
	}
	.form .row {
		grid-column: 1 / -1;
	}
	.stats {
		font-size: 12px;
		margin: 8px 0 0;
	}
</style>

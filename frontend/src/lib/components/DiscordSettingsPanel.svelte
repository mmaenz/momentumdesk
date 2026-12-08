<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import SecretInput from '$lib/components/SecretInput.svelte';

	interface DiscordView {
		configured: boolean;
		webhookHint: string | null;
		enabled: boolean;
		minScore: number;
		maxAgeMinutes: number;
		minPrice: number | null;
		maxPrice: number | null;
		lastSentAt: string | null;
		lastError: string | null;
	}

	const URL = '/api/admin/discord';
	let view = $state<DiscordView | null>(null);
	let webhookUrl = $state('');
	let enabled = $state(false);
	let minScore = $state(4);
	let maxAgeMinutes = $state(60);
	let minPrice = $state<number | string | null>(null);
	let maxPrice = $state<number | string | null>(null);
	let msg = $state<{ ok: boolean; text: string } | null>(null);
	let busy = $state(false);

	function show(v: DiscordView) {
		view = v;
		enabled = v.enabled;
		minScore = v.minScore;
		maxAgeMinutes = v.maxAgeMinutes;
		minPrice = v.minPrice;
		maxPrice = v.maxPrice;
		webhookUrl = '';
	}

	onMount(() => {
		api.get<DiscordView>(URL).then(show).catch((e) => (msg = { ok: false, text: errorText(e) }));
	});

	const price = (v: number | string | null) => (v === null || v === '' ? null : Number(v));

	async function put(url: string | null, on: boolean) {
		return api.put<DiscordView>(URL, {
			webhookUrl: url,
			enabled: on,
			minScore: Number(minScore),
			maxAgeMinutes: Number(maxAgeMinutes),
			minPrice: price(minPrice),
			maxPrice: price(maxPrice)
		});
	}

	async function run(action: () => Promise<DiscordView>, ok: string) {
		busy = true;
		try {
			show(await action());
			msg = { ok: true, text: ok };
		} catch (err) {
			msg = { ok: false, text: errorText(err) };
		} finally {
			busy = false;
		}
	}

	function save(e: SubmitEvent) {
		e.preventDefault();
		const url = webhookUrl.trim() || null;
		// a newly entered webhook turns the notifications on
		run(() => put(url, url ? true : enabled), 'Saved.');
	}
</script>

<section class="panel" id="discord">
	<h2>Discord notifications <span class="badge">admin</span></h2>
	<p class="muted">
		Posts positive news to one Discord channel for everyone, as soon as it is rated (each item once). In Discord: Server
		Settings → Integrations → Webhooks → New Webhook, choose the channel (e.g. #news), Copy Webhook URL. You need the
		"Manage Webhooks" permission on the server. The URL is stored encrypted and never shown again.
	</p>
	{#if view}
		<form class="form" onsubmit={save}>
			<label class="wide">
				Webhook URL {#if view.configured}<span class="muted">(saved {view.webhookHint}; enter a new one to replace it)</span>{/if}
				<SecretInput bind:value={webhookUrl} placeholder="https://discord.com/api/webhooks/…" />
			</label>
			<label>
				Post news rated
				<select bind:value={minScore}>
					<option value={4}>positive or very positive (4–5)</option>
					<option value={5}>only very positive (5)</option>
				</select>
			</label>
			<label>
				Only news up to (minutes old)
				<input type="number" min="5" max="1440" step="5" bind:value={maxAgeMinutes} required />
			</label>
			<label>
				Min price (USD, optional)
				<input type="number" min="0" step="0.01" bind:value={minPrice} placeholder="any" />
			</label>
			<label>
				Max price (USD, optional)
				<input type="number" min="0" step="0.01" bind:value={maxPrice} placeholder="any" />
			</label>
			<div class="wide">
				<label class="check"><input type="checkbox" bind:checked={enabled} disabled={!view.configured && !webhookUrl.trim()} /> Notifications on</label>
			</div>
			<div class="row">
				<button class="primary" disabled={busy}>Save</button>
				{#if view.configured}
					<button type="button" disabled={busy} onclick={() => run(() => api.post<DiscordView>(`${URL}/test`, {}), 'Test message sent. Check the Discord channel.')}>Send test message</button>
					<button type="button" class="ghost" disabled={busy} onclick={() => run(() => put('', false), 'Webhook removed.')}>Remove webhook</button>
				{/if}
				{#if msg}<span class={msg.ok ? 'ok' : 'error'}>{msg.text}</span>{/if}
			</div>
		</form>
		{#if view.lastError}
			<p class="error stats">Last send failed: {view.lastError}</p>
		{:else if view.lastSentAt}
			<p class="muted stats">Last message sent {new Date(view.lastSentAt).toLocaleString()}</p>
		{/if}
	{:else if msg}
		<div class="error">{msg.text}</div>
	{/if}
</section>

<style>
	.form {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
		gap: 12px;
		align-items: end;
	}
	.form .wide,
	.form .row {
		grid-column: 1 / -1;
	}
	.stats {
		font-size: 12px;
		margin: 8px 0 0;
	}
</style>

<script lang="ts">
	import { onMount } from 'svelte';
	import { api, errorText } from '$lib/api';
	import type { ApiKeyView } from '$lib/types';

	let apiKeys = $state<ApiKeyView[]>([]);
	let keyEdits = $state<Record<string, string>>({});
	let keysMsg = $state<{ ok: boolean; text: string } | null>(null);

	onMount(async () => {
		try {
			apiKeys = await api.get<ApiKeyView[]>('/api/admin/api-keys');
			keyEdits = {};
		} catch (err) {
			keysMsg = { ok: false, text: errorText(err) };
		}
	});

	async function saveKeys(e: SubmitEvent) {
		e.preventDefault();
		const body = Object.fromEntries(Object.entries(keyEdits).filter(([, v]) => v.trim() !== ''));
		if (Object.keys(body).length === 0) {
			keysMsg = { ok: false, text: 'Nothing to save: type a new value first' };
			return;
		}
		try {
			apiKeys = await api.put<ApiKeyView[]>('/api/admin/api-keys', body);
			keyEdits = {};
			keysMsg = { ok: true, text: 'API keys saved; services reconnect automatically' };
		} catch (err) {
			keysMsg = { ok: false, text: errorText(err) };
		}
	}

	async function clearKey(k: ApiKeyView) {
		if (!confirm(`Remove the stored ${k.label}?`)) return;
		try {
			apiKeys = await api.put<ApiKeyView[]>('/api/admin/api-keys', { [k.name]: '' });
			keysMsg = { ok: true, text: 'Removed' };
		} catch (err) {
			keysMsg = { ok: false, text: errorText(err) };
		}
	}
</script>

<section class="panel" id="api-keys">
	<h2>API keys</h2>
	<p class="muted">
		Market data, news and float lookups for the whole instance. Free keys:
		<a href="https://alpaca.markets" target="_blank" rel="noreferrer">alpaca.markets</a> (market data, required for scanners),
		<a href="https://site.financialmodelingprep.com" target="_blank" rel="noreferrer">FMP</a> (real float),
		<a href="https://finnhub.io" target="_blank" rel="noreferrer">Finnhub</a>. Secrets are stored encrypted; leave a field
		empty to keep its current value.
	</p>
	<form onsubmit={saveKeys}>
		<table>
			<thead><tr><th>Key</th><th>Current</th><th>New value</th><th></th></tr></thead>
			<tbody>
				{#each apiKeys as k (k.name)}
					<tr>
						<td>{k.label}</td>
						<td class="mono">
							{#if k.configured}{k.hint}{#if k.source === 'environment'} <span class="muted">(from .env)</span>{/if}
							{:else}<span class="muted">not set</span>{/if}
						</td>
						<td>
							<input
								type={k.secret ? 'password' : 'text'}
								autocomplete="off"
								placeholder={k.configured ? 'change…' : 'add…'}
								bind:value={keyEdits[k.name]}
							/>
						</td>
						<td class="num">
							{#if k.source === 'settings'}<button type="button" class="small ghost" onclick={() => clearKey(k)} aria-label="Remove">✕</button>{/if}
						</td>
					</tr>
				{/each}
			</tbody>
		</table>
		<div class="row spaced"><button class="primary">Save API keys</button>
			{#if keysMsg}<span class={keysMsg.ok ? 'ok' : 'error'}>{keysMsg.text}</span>{/if}</div>
	</form>
</section>

<style>
	.spaced {
		margin-top: 16px;
	}
</style>

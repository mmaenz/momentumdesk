<script lang="ts">
	import { selectBroker, session } from '$lib/session.svelte';
	import IbkrGatewayStatus from './IbkrGatewayStatus.svelte';

	const NAMES = { ALPACA: 'Alpaca', IBKR: 'IBKR' } as const;
</script>

<div class="broker-toggle" role="radiogroup" aria-label="Broker and market data source">
	<span class="muted label">Broker</span>
	{#each session.brokers as b (b.id)}
		<button
			class="small"
			role="radio"
			aria-checked={b.id === session.brokerId}
			class:active={b.id === session.brokerId}
			title="{b.label} · market data, charts and orders from {NAMES[b.type]}"
			onclick={() => selectBroker(b.id)}
		>
			<strong>{NAMES[b.type]}</strong>
			{#if b.label && b.label !== NAMES[b.type]}<span class="sub">{b.label}</span>{/if}
			<span class="mode" class:live={!b.paper}>{b.paper ? 'paper' : 'live'}</span>
		</button>
	{:else}
		<span class="muted">No broker connected. <a href="/profile">Add Alpaca or IBKR</a> to load market data.</span>
	{/each}
	{#if session.brokers.some((b) => b.type === 'IBKR')}<IbkrGatewayStatus />{/if}
</div>

<style>
	.broker-toggle {
		display: flex;
		align-items: center;
		gap: 6px;
		flex-wrap: wrap;
	}
	.label {
		font-size: 11px;
		text-transform: uppercase;
		letter-spacing: 0.04em;
		margin-right: 2px;
	}
	button {
		display: inline-flex;
		align-items: baseline;
		gap: 6px;
	}
	button.active {
		background: var(--accent);
		border-color: var(--accent);
		color: white;
	}
	.sub {
		opacity: 0.8;
		max-width: 140px;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}
	.mode {
		font-size: 10px;
		text-transform: uppercase;
		opacity: 0.75;
	}
	.mode.live {
		color: var(--warn);
		opacity: 1;
	}
	button.active .mode.live {
		color: #fde68a;
	}
</style>

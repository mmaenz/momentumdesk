<script lang="ts" module>
	export type StepState = 'wait' | 'run' | 'ok' | 'fail';
	export interface Step {
		label: string;
		state: StepState;
		/** milliseconds the step took, once finished */
		ms?: number;
		note?: string;
	}
</script>

<script lang="ts">
	import { onMount } from 'svelte';

	let { title, steps }: { title: string; steps: Step[] } = $props();

	const started = performance.now();
	let elapsed = $state(0);
	onMount(() => {
		const t = setInterval(() => (elapsed = performance.now() - started), 100);
		return () => clearInterval(t);
	});

	const fmt = (ms: number) => (ms < 1000 ? `${Math.round(ms)} ms` : `${(ms / 1000).toFixed(1)} s`);
</script>

<div class="boot" role="status" aria-live="polite">
	<div class="spinner" aria-hidden="true"></div>
	<h2>{title}</h2>
	<ol>
		{#each steps as s}
			<li class={s.state}>
				<span class="icon" aria-hidden="true">
					{#if s.state === 'run'}<span class="mini"></span>
					{:else if s.state === 'ok'}✓
					{:else if s.state === 'fail'}✕
					{:else}·{/if}
				</span>
				<span class="label">{s.label}{#if s.note}<span class="note"> — {s.note}</span>{/if}</span>
				<span class="ms">{s.ms != null ? fmt(s.ms) : ''}</span>
			</li>
		{/each}
	</ol>
	<p class="muted total">{fmt(elapsed)}</p>
</div>

<style>
	.boot {
		max-width: 420px;
		margin: 12vh auto 0;
		padding: 24px 28px;
		background: var(--panel);
		border: 1px solid var(--border);
		border-radius: var(--radius);
		display: grid;
		justify-items: center;
		gap: 14px;
	}
	h2 {
		margin: 0;
		font-size: 15px;
		font-weight: 600;
	}
	.spinner {
		width: 34px;
		height: 34px;
		border: 3px solid var(--border);
		border-top-color: var(--accent);
		border-radius: 50%;
		animation: spin 0.8s linear infinite;
	}
	.mini {
		display: inline-block;
		width: 10px;
		height: 10px;
		border: 2px solid var(--border);
		border-top-color: var(--accent);
		border-radius: 50%;
		animation: spin 0.8s linear infinite;
	}
	@keyframes spin {
		to {
			transform: rotate(360deg);
		}
	}
	ol {
		list-style: none;
		margin: 0;
		padding: 0;
		width: 100%;
		display: grid;
		gap: 6px;
	}
	li {
		display: grid;
		grid-template-columns: 18px 1fr auto;
		align-items: center;
		gap: 8px;
		color: var(--muted);
	}
	li.run {
		color: var(--text);
	}
	li.ok .icon {
		color: var(--up);
	}
	li.fail,
	li.fail .icon {
		color: var(--down);
	}
	.icon {
		text-align: center;
	}
	.note {
		color: var(--muted);
	}
	.ms {
		font-family: var(--mono);
		font-size: 12px;
		font-variant-numeric: tabular-nums;
	}
	.total {
		margin: 0;
		font-family: var(--mono);
		font-size: 12px;
	}
	@media (prefers-reduced-motion: reduce) {
		.spinner,
		.mini {
			animation-duration: 2.4s;
		}
	}
</style>

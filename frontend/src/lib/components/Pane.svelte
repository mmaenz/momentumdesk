<!--
  One dashboard window: fills its place in the split layout, with a button to maximize it: the splits give it all the
  room except the other windows' minimum sizes, so nothing overlaps (Escape or the button restores it). The window
  stays mounted, so a chart keeps its state.
-->
<script lang="ts">
	import type { Snippet } from 'svelte';

	let {
		id,
		label,
		maximized = $bindable<string | null>(null),
		canMaximize = true,
		children
	}: { id: string; label: string; maximized?: string | null; canMaximize?: boolean; children: Snippet } = $props();

	const isMax = $derived(maximized === id);
</script>

<div class="pane" class:maximized={isMax} data-pane={id}>
	{@render children()}
	{#if canMaximize}<button
		type="button"
		class="max"
		title={isMax ? `Restore ${label} (Esc)` : `Maximize ${label}`}
		aria-label={isMax ? `Restore ${label}` : `Maximize ${label}`}
		aria-pressed={isMax}
		onclick={() => (maximized = isMax ? null : id)}
	>{isMax ? '❐' : '⛶'}</button>{/if}
</div>

<style>
	.pane {
		position: relative;
		flex: 1 1 auto;
		display: flex;
		flex-direction: column;
		min-width: 0;
		min-height: 0;
	}
	.max {
		position: absolute;
		top: 6px;
		right: 6px;
		z-index: 2;
		width: 22px;
		height: 22px;
		padding: 0;
		line-height: 1;
		font-size: 13px;
		border-radius: 4px;
		background: var(--panel-2);
		border: 1px solid var(--border);
		color: var(--muted);
		cursor: pointer;
		opacity: 0.75;
	}
	.max:hover,
	.max:focus-visible {
		opacity: 1;
		color: var(--text);
	}
</style>

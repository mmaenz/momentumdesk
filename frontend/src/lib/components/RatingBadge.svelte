<script lang="ts">
	import { CATALYST_LABEL, SCORE_LABEL } from '$lib/ratings.svelte';
	import type { Rating } from '$lib/types';

	let { rating, compact = false }: { rating: Rating; compact?: boolean } = $props();

	const tip = $derived(
		rating.score == null
			? `Not rated: ${rating.error ?? 'unknown reason'}`
			: `AI rating ${rating.score}/5 · ${SCORE_LABEL[rating.score]}` +
					(rating.catalyst ? ` · ${CATALYST_LABEL(rating.catalyst)}` : '') +
					(rating.summary ? `\n${rating.summary}` : '') +
					`\n${rating.shared ? 'Shared rating' : 'Your AI'}: ${rating.model ?? rating.provider}`
	);
</script>

{#if rating.score == null}
	<span class="badge na" title={tip}>AI –</span>
{:else}
	<span class="badge s{rating.score}" title={tip}>
		{rating.score}{#if !compact}<span class="lbl">&nbsp;{SCORE_LABEL[rating.score]}</span>{/if}
	</span>
{/if}

<style>
	.badge {
		display: inline-flex;
		align-items: center;
		font-size: 11px;
		font-weight: 600;
		line-height: 16px;
		padding: 0 6px;
		border-radius: 999px;
		white-space: nowrap;
		cursor: help;
		border: 1px solid transparent;
		font-variant-numeric: tabular-nums;
	}
	.lbl {
		font-weight: 500;
	}
	.s5 {
		background: rgba(34, 197, 94, 0.22);
		color: #4ade80;
		border-color: rgba(34, 197, 94, 0.5);
	}
	.s4 {
		background: rgba(34, 197, 94, 0.1);
		color: #86efac;
	}
	.s3 {
		background: rgba(125, 136, 153, 0.15);
		color: var(--muted);
	}
	.s2 {
		background: rgba(239, 68, 68, 0.1);
		color: #fca5a5;
	}
	.s1 {
		background: rgba(239, 68, 68, 0.22);
		color: #f87171;
		border-color: rgba(239, 68, 68, 0.5);
	}
	.na {
		color: var(--muted);
		border-color: var(--border);
	}
</style>

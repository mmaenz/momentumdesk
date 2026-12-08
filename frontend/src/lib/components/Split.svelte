<!--
  Two panes side by side (dir="row") or on top of each other (dir="col"), divided by a handle that is dragged to
  resize them (keyboard: arrow keys; double-click: back to the default). The share is remembered per key in this
  browser. Panes never overlap: they always share the space of the split. stacked: no handle, panes in a column at
  their natural height (narrow screens). force: 'a' or 'b' gives that pane all the room except the other pane's
  minimum (maximized window), without changing the remembered share.
-->
<script lang="ts">
	import type { Snippet } from 'svelte';

	let {
		dir = 'row',
		key,
		initial = 0.5,
		min = 120,
		minA,
		minB,
		stacked = false,
		force = null,
		ondrag,
		a,
		b
	}: {
		dir?: 'row' | 'col';
		key: string;
		initial?: number;
		/** smallest size of each pane in px */
		min?: number;
		/** smallest size of pane a / b, px (default: min); e.g. a pane that holds a split of two */
		minA?: number;
		minB?: number;
		stacked?: boolean;
		force?: 'a' | 'b' | null;
		/** the user started dragging the handle */
		ondrag?: () => void;
		a: Snippet;
		b: Snippet;
	} = $props();

	const STORE = 'momentumdesk.split.';
	let el = $state<HTMLDivElement | null>(null);
	let ratio = $state(load());
	let dragging = $state(false);
	const loA = $derived(minA ?? min);
	const loB = $derived(minB ?? min);
	/** size of the split along its direction, px */
	let size = $state(0);

	$effect(() => {
		if (!el) return;
		const node = el;
		const ro = new ResizeObserver(() => {
			const r = node.getBoundingClientRect();
			size = dir === 'row' ? r.width : r.height;
		});
		ro.observe(node);
		return () => ro.disconnect();
	});

	/** the share shown: the remembered one, or all but the other pane's minimum when forced */
	const shown = $derived.by(() => {
		if (size <= 0) return ratio;
		if (force === 'a') return Math.max(0.5, 1 - (loB + 4) / size);
		if (force === 'b') return Math.min(0.5, (loA + 4) / size);
		return clamp(ratio);
	});

	function load(): number {
		try {
			const v = Number(localStorage.getItem(STORE + key));
			return v > 0 && v < 1 ? v : initial;
		} catch {
			return initial;
		}
	}

	function save() {
		try {
			localStorage.setItem(STORE + key, String(ratio));
		} catch {
			/* private mode */
		}
	}

	function clamp(r: number): number {
		if (!el) return r;
		const rect = el.getBoundingClientRect();
		const total = dir === 'row' ? rect.width : rect.height;
		if (total <= 0) return r;
		const lo = Math.min(0.5, (loA + 4) / total);
		const hi = Math.max(0.5, 1 - (loB + 4) / total);
		return Math.min(hi, Math.max(lo, r));
	}

	function down(e: PointerEvent) {
		if (!el || e.button !== 0) return;
		e.preventDefault();
		const rect = el.getBoundingClientRect();
		const start = dir === 'row' ? rect.left : rect.top;
		const total = dir === 'row' ? rect.width : rect.height;
		dragging = true;
		ondrag?.();
		const move = (ev: PointerEvent) => {
			ratio = clamp(((dir === 'row' ? ev.clientX : ev.clientY) - start) / total);
		};
		const up = () => {
			dragging = false;
			window.removeEventListener('pointermove', move);
			window.removeEventListener('pointerup', up);
			save();
		};
		window.addEventListener('pointermove', move);
		window.addEventListener('pointerup', up);
	}

	function key_(e: KeyboardEvent) {
		const back = dir === 'row' ? 'ArrowLeft' : 'ArrowUp';
		const fwd = dir === 'row' ? 'ArrowRight' : 'ArrowDown';
		if (e.key !== back && e.key !== fwd) return;
		e.preventDefault();
		ondrag?.();
		ratio = clamp(ratio + (e.key === fwd ? 0.02 : -0.02));
		save();
	}

	function reset() {
		ratio = initial;
		try {
			localStorage.removeItem(STORE + key);
		} catch {
			/* ignore */
		}
	}
</script>

<div class="split dir-{dir}" class:stacked class:dragging bind:this={el}>
	<div class="part first" style:flex-basis={stacked ? null : `calc(${shown * 100}% - 4px)`} style:--min="{loA}px">
		{@render a()}
	</div>
	{#if !stacked}
		<!-- a focusable separator is an interactive widget (ARIA): drag, arrow keys, double-click -->
		<!-- svelte-ignore a11y_no_noninteractive_tabindex, a11y_no_noninteractive_element_interactions -->
		<div
			class="gutter"
			role="separator"
			aria-orientation={dir === 'row' ? 'vertical' : 'horizontal'}
			aria-valuenow={Math.round(shown * 100)}
			aria-valuemin={0}
			aria-valuemax={100}
			tabindex="0"
			title="Drag to resize · double-click to reset"
			onpointerdown={down}
			ondblclick={reset}
			onkeydown={key_}
		></div>
	{/if}
	<div class="part second" style:--min="{loB}px">
		{@render b()}
	</div>
</div>

<style>
	.split {
		display: flex;
		width: 100%;
		height: 100%;
		min-width: 0;
		min-height: 0;
	}
	.split.dir-row {
		flex-direction: row;
	}
	.split.dir-col {
		flex-direction: column;
	}
	.part {
		display: flex;
		flex-direction: column;
		min-width: 0;
		min-height: 0;
	}
	.first {
		flex-grow: 0;
		flex-shrink: 0;
		transition: flex-basis 0.15s ease;
	}
	.dragging > .first {
		transition: none;
	}
	.second {
		flex: 1 1 0;
	}
	.dir-row > .part {
		min-width: var(--min);
	}
	.dir-col > .part {
		min-height: var(--min);
	}
	/* 8 px grab area with a visible line in the middle */
	.gutter {
		flex: 0 0 8px;
		position: relative;
		touch-action: none;
		border-radius: 3px;
	}
	.gutter::after {
		content: '';
		position: absolute;
		background: var(--border);
		border-radius: 1px;
	}
	.dir-row > .gutter::after {
		top: 0;
		bottom: 0;
		left: 3px;
		width: 2px;
	}
	.dir-col > .gutter::after {
		left: 0;
		right: 0;
		top: 3px;
		height: 2px;
	}
	.dir-row > .gutter {
		cursor: col-resize;
	}
	.dir-col > .gutter {
		cursor: row-resize;
	}
	.gutter:hover::after,
	.gutter:focus-visible::after,
	.dragging > .gutter::after {
		background: var(--accent);
	}
	.gutter:focus-visible {
		outline: none;
	}
	.dragging {
		user-select: none;
	}
	.dragging.dir-row {
		cursor: col-resize;
	}
	.dragging.dir-col {
		cursor: row-resize;
	}
	/* narrow screens: one column, natural heights, the page scrolls */
	.split.stacked {
		flex-direction: column;
		height: auto;
		gap: 10px;
	}
	.stacked > .part {
		min-width: 0;
		min-height: 0;
	}
</style>

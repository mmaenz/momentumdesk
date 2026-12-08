<script lang="ts">
	import type { JournalEntry } from '$lib/types';

	let { entries }: { entries: JournalEntry[] } = $props();
	let el: HTMLDivElement;
	let canvas: HTMLCanvasElement;
	let size = $state({ w: 0, h: 0 });
	let hover = $state<number | null>(null);

	const AXIS_W = 72;
	const TIME_H = 22;

	/** Cumulative P&L after each closed trade (display currency, already converted by the backend). */
	const points = $derived.by(() => {
		let total = 0;
		return entries
			.filter((e) => e.pnlConverted != null)
			.sort((a, b) => Date.parse(a.exitTime ?? a.entryTime) - Date.parse(b.exitTime ?? b.entryTime))
			.map((e) => {
				const pnl = Number(e.pnlConverted);
				total += pnl;
				return { t: Date.parse(e.exitTime ?? e.entryTime), pnl, total };
			});
	});

	$effect(() => {
		const ro = new ResizeObserver(() => {
			const r = el.getBoundingClientRect();
			size = { w: Math.floor(r.width), h: Math.floor(r.height) };
		});
		ro.observe(el);
		return () => ro.disconnect();
	});

	function nice(raw: number) {
		if (!(raw > 0)) return 1;
		const e = Math.pow(10, Math.floor(Math.log10(raw)));
		const f = raw / e;
		return (f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10) * e;
	}

	$effect(() => {
		const { w, h } = size;
		const pts = points;
		const hv = hover;
		if (!canvas || !w || !h) return;
		const dpr = window.devicePixelRatio || 1;
		canvas.width = Math.round(w * dpr);
		canvas.height = Math.round(h * dpr);
		const ctx = canvas.getContext('2d')!;
		ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
		ctx.fillStyle = '#121720';
		ctx.fillRect(0, 0, w, h);
		ctx.font = '11px -apple-system, BlinkMacSystemFont, Inter, "Segoe UI", Roboto, sans-serif';
		ctx.textBaseline = 'middle';
		const plotW = w - AXIS_W;
		const plotH = h - TIME_H;
		ctx.strokeStyle = '#232b38';
		ctx.beginPath();
		ctx.moveTo(plotW + 0.5, 0);
		ctx.lineTo(plotW + 0.5, h);
		ctx.moveTo(0, plotH + 0.5);
		ctx.lineTo(w, plotH + 0.5);
		ctx.stroke();
		if (!pts.length) {
			ctx.fillStyle = '#7d8899';
			ctx.textAlign = 'center';
			ctx.fillText('No closed trades yet', plotW / 2, plotH / 2);
			return;
		}

		// equity line in the top 75 %, per-trade bars in the bottom 25 %
		const eqH = plotH * 0.72;
		const lo = Math.min(0, ...pts.map((p) => p.total));
		const hi = Math.max(0, ...pts.map((p) => p.total));
		const pad = (hi - lo || 1) * 0.08;
		const min = lo - pad;
		const max = hi + pad;
		const step = plotW / pts.length;
		const x = (i: number) => (i + 0.5) * step;
		const y = (v: number) => 6 + ((max - v) / (max - min)) * (eqH - 6);

		// grid + axis
		const tick = nice((max - min) / Math.max(2, Math.floor(eqH / 40)));
		ctx.strokeStyle = '#1b2230';
		ctx.fillStyle = '#9aa4b2';
		ctx.textAlign = 'left';
		ctx.beginPath();
		for (let v = Math.ceil(min / tick) * tick; v <= max; v += tick) {
			const yy = Math.round(y(v)) + 0.5;
			ctx.moveTo(0, yy);
			ctx.lineTo(plotW, yy);
			ctx.fillText(v.toFixed(Math.abs(tick) >= 1 ? 0 : 2), plotW + 6, yy);
		}
		ctx.stroke();

		// area above / below zero
		const zero = y(0);
		const path = () => {
			ctx.beginPath();
			ctx.moveTo(x(0), zero);
			pts.forEach((p, i) => ctx.lineTo(x(i), y(p.total)));
			ctx.lineTo(x(pts.length - 1), zero);
			ctx.closePath();
		};
		for (const [color, top, height] of [
			['rgba(34,197,94,.18)', 0, zero],
			['rgba(239,68,68,.18)', zero, eqH - zero]
		] as [string, number, number][]) {
			ctx.save();
			ctx.beginPath();
			ctx.rect(0, top, plotW, height);
			ctx.clip();
			path();
			ctx.fillStyle = color;
			ctx.fill();
			ctx.restore();
		}
		for (const [color, top, height] of [
			['#22c55e', 0, zero],
			['#ef4444', zero, eqH - zero]
		] as [string, number, number][]) {
			ctx.save();
			ctx.beginPath();
			ctx.rect(0, top, plotW, height);
			ctx.clip();
			ctx.strokeStyle = color;
			ctx.lineWidth = 1.5;
			ctx.beginPath();
			pts.forEach((p, i) => (i ? ctx.lineTo(x(i), y(p.total)) : ctx.moveTo(x(i), y(p.total))));
			ctx.stroke();
			ctx.restore();
		}
		ctx.strokeStyle = '#2a3342';
		ctx.setLineDash([3, 3]);
		ctx.beginPath();
		ctx.moveTo(0, Math.round(zero) + 0.5);
		ctx.lineTo(plotW, Math.round(zero) + 0.5);
		ctx.stroke();
		ctx.setLineDash([]);

		// per-trade P&L bars
		const barTop = eqH + 6;
		const barH = plotH - barTop - 4;
		const maxAbs = Math.max(...pts.map((p) => Math.abs(p.pnl))) || 1;
		const mid = barTop + barH / 2;
		const bw = Math.max(1, Math.min(14, step * 0.7));
		pts.forEach((p, i) => {
			const hgt = (Math.abs(p.pnl) / maxAbs) * (barH / 2);
			ctx.fillStyle = p.pnl >= 0 ? 'rgba(34,197,94,.6)' : 'rgba(239,68,68,.6)';
			ctx.fillRect(x(i) - bw / 2, p.pnl >= 0 ? mid - hgt : mid, bw, Math.max(1, hgt));
		});

		// date labels
		ctx.fillStyle = '#9aa4b2';
		ctx.textAlign = 'center';
		const every = Math.max(1, Math.ceil(90 / step));
		for (let i = 0; i < pts.length; i += every) {
			const d = new Date(pts[i].t);
			ctx.fillText(d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' }), Math.min(plotW - 30, Math.max(30, x(i))), h - TIME_H / 2);
		}

		// hover readout
		if (hv != null && pts[hv]) {
			const p = pts[hv];
			ctx.strokeStyle = 'rgba(154,164,178,.55)';
			ctx.setLineDash([4, 4]);
			ctx.beginPath();
			ctx.moveTo(Math.round(x(hv)) + 0.5, 0);
			ctx.lineTo(Math.round(x(hv)) + 0.5, plotH);
			ctx.stroke();
			ctx.setLineDash([]);
			ctx.fillStyle = '#fff';
			ctx.beginPath();
			ctx.arc(x(hv), y(p.total), 3, 0, Math.PI * 2);
			ctx.fill();
			const text = `${new Date(p.t).toLocaleString()} · trade ${p.pnl >= 0 ? '+' : ''}${p.pnl.toFixed(2)} · total ${p.total.toFixed(2)}`;
			ctx.textAlign = 'left';
			ctx.fillStyle = '#d7dde8';
			ctx.fillText(text, 8, 12);
		}
	});

	function move(e: PointerEvent) {
		const r = canvas.getBoundingClientRect();
		const mx = e.clientX - r.left;
		const plotW = size.w - AXIS_W;
		const i = Math.floor(mx / (plotW / Math.max(1, points.length)));
		hover = mx <= plotW && i >= 0 && i < points.length ? i : null;
	}
</script>

<div class="equity" bind:this={el}>
	<canvas bind:this={canvas} onpointermove={move} onpointerleave={() => (hover = null)}></canvas>
</div>

<style>
	.equity {
		position: relative;
		height: 260px;
		width: 100%;
		border-radius: 4px;
		overflow: hidden;
	}
	canvas {
		position: absolute;
		inset: 0;
		width: 100%;
		height: 100%;
	}
</style>

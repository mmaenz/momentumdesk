/**
 * Self-drawn candlestick chart on one <canvas>: price pane (candles, volume, overlay lines, price lines) and an
 * optional MACD pane sharing the time axis. Mouse wheel zooms, drag pans, double-click fits, hover shows a crosshair.
 *
 * Times are "chart time": epoch seconds shifted to New York wall-clock (see indicators.chartTime), so they are
 * formatted with the UTC getters.
 */

export interface LineSeries {
	values: (number | null)[];
	color: string;
	width?: number;
	dash?: number[];
}

export interface PriceLevel {
	price: number;
	color: string;
	title: string;
}

export interface CandleData {
	time: number[];
	open: number[];
	high: number[];
	low: number[];
	close: number[];
	volume: number[];
	overlays: LineSeries[];
	macd: { macd: (number | null)[]; signal: (number | null)[]; hist: (number | null)[] } | null;
	levels: PriceLevel[];
	/** daily bars: the time axis shows dates only */
	daily: boolean;
	/** per bar: recorded history (drawn in muted, yellowed colours) */
	recorded?: boolean[];
}

const C = {
	bg: '#121720',
	grid: '#1b2230',
	border: '#232b38',
	text: '#9aa4b2',
	up: '#22c55e',
	down: '#ef4444',
	upVol: 'rgba(34,197,94,.45)',
	downVol: 'rgba(239,68,68,.45)',
	// recorded history: green and red shifted towards dark yellow, so they read as "old"
	oldUp: '#8f9a3c',
	oldDown: '#b0663a',
	oldUpVol: 'rgba(143,154,60,.4)',
	oldDownVol: 'rgba(176,102,58,.4)',
	cross: 'rgba(154,164,178,.55)',
	label: '#2a3342',
	macd: '#3b82f6',
	signal: '#f97316'
};
const AXIS_W = 72;
const TIME_H = 22;
const FONT = '11px -apple-system, BlinkMacSystemFont, Inter, "Segoe UI", Roboto, sans-serif';
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

interface Pane {
	top: number;
	height: number;
	min: number;
	max: number;
}

const EMPTY: CandleData = {
	time: [],
	open: [],
	high: [],
	low: [],
	close: [],
	volume: [],
	overlays: [],
	macd: null,
	levels: [],
	daily: false
};

export class CandleChart {
	private canvas: HTMLCanvasElement;
	private ctx: CanvasRenderingContext2D;
	private ro: ResizeObserver;
	private data: CandleData = EMPTY;
	private w = 0;
	private h = 0;
	/** pixels per bar */
	private spacing = 6;
	/** bar index (fractional) at the right edge of the plot */
	private right = 0;
	private hover: { x: number; y: number } | null = null;
	private drag: { x: number; right: number } | null = null;
	private frame = 0;
	private showMacd = true;
	private price: Pane = { top: 0, height: 0, min: 0, max: 1 };
	private macdPane: Pane = { top: 0, height: 0, min: -1, max: 1 };

	constructor(private el: HTMLElement) {
		this.canvas = document.createElement('canvas');
		this.canvas.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;touch-action:none;cursor:crosshair';
		if (getComputedStyle(el).position === 'static') el.style.position = 'relative';
		el.appendChild(this.canvas);
		this.ctx = this.canvas.getContext('2d')!;
		this.ro = new ResizeObserver(() => this.resize());
		this.ro.observe(el);
		this.canvas.addEventListener('wheel', this.onWheel, { passive: false });
		this.canvas.addEventListener('pointerdown', this.onDown);
		this.canvas.addEventListener('pointermove', this.onMove);
		this.canvas.addEventListener('pointerup', this.onUp);
		this.canvas.addEventListener('pointercancel', this.onUp);
		this.canvas.addEventListener('pointerleave', this.onLeave);
		this.canvas.addEventListener('dblclick', this.onDbl);
		this.resize();
	}

	destroy() {
		cancelAnimationFrame(this.frame);
		this.ro.disconnect();
		this.canvas.remove();
	}

	/** Replaces the data. fit: show all bars; otherwise keep the view and follow new bars when at the right edge. */
	setData(data: CandleData, fit: boolean) {
		const prevLen = this.data.time.length;
		const following = this.right >= prevLen - 1.5;
		this.data = data;
		const n = data.time.length;
		if (fit || prevLen === 0) this.fit();
		else if (following && n > prevLen) this.right += n - prevLen;
		this.invalidate();
	}

	setMacdVisible(show: boolean) {
		this.showMacd = show;
		this.invalidate();
	}

	/** Shows all bars; a long series (e.g. 1m with recorded history) only its latest part, readable: drag to go back. */
	fit() {
		const n = this.data.time.length;
		const plotW = Math.max(1, this.w - AXIS_W);
		this.spacing = n ? Math.min(40, Math.max(n > 600 ? 3 : 1, plotW / (n + 3))) : 6;
		this.right = n - 1 + 2;
		this.invalidate();
	}

	private resize() {
		const r = this.el.getBoundingClientRect();
		const dpr = window.devicePixelRatio || 1;
		this.w = Math.max(1, Math.floor(r.width));
		this.h = Math.max(1, Math.floor(r.height));
		this.canvas.width = Math.round(this.w * dpr);
		this.canvas.height = Math.round(this.h * dpr);
		this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
		this.draw();
	}

	private invalidate() {
		cancelAnimationFrame(this.frame);
		this.frame = requestAnimationFrame(() => this.draw());
	}

	// ---- coordinates ----

	private get plotW() {
		return this.w - AXIS_W;
	}

	private x(i: number) {
		return this.plotW - (this.right - i + 0.5) * this.spacing;
	}

	private index(x: number) {
		return Math.round(this.right - (this.plotW - x) / this.spacing + 0.5);
	}

	private y(p: Pane, v: number) {
		return p.top + ((p.max - v) / (p.max - p.min || 1)) * p.height;
	}

	private value(p: Pane, y: number) {
		return p.max - ((y - p.top) / p.height) * (p.max - p.min);
	}

	private visible(): [number, number] {
		const n = this.data.time.length;
		const from = Math.max(0, Math.floor(this.right - this.plotW / this.spacing));
		const to = Math.min(n - 1, Math.ceil(this.right));
		return [from, to];
	}

	// ---- interaction ----

	private onWheel = (e: WheelEvent) => {
		if (!this.data.time.length) return;
		e.preventDefault();
		if (Math.abs(e.deltaX) > Math.abs(e.deltaY)) {
			this.right += e.deltaX / this.spacing;
		} else {
			const rect = this.canvas.getBoundingClientRect();
			const mx = Math.min(this.plotW, e.clientX - rect.left);
			const anchor = this.right - (this.plotW - mx) / this.spacing;
			const factor = Math.exp(-e.deltaY * 0.0015);
			this.spacing = Math.min(60, Math.max(0.5, this.spacing * factor));
			this.right = anchor + (this.plotW - mx) / this.spacing;
		}
		this.clampView();
		this.invalidate();
	};

	private onDown = (e: PointerEvent) => {
		if (e.button !== 0) return;
		this.canvas.setPointerCapture(e.pointerId);
		this.drag = { x: e.clientX, right: this.right };
		this.canvas.style.cursor = 'grabbing';
	};

	private onMove = (e: PointerEvent) => {
		const rect = this.canvas.getBoundingClientRect();
		this.hover = { x: e.clientX - rect.left, y: e.clientY - rect.top };
		if (this.drag) {
			this.right = this.drag.right - (e.clientX - this.drag.x) / this.spacing;
			this.clampView();
		}
		this.invalidate();
	};

	private onUp = (e: PointerEvent) => {
		if (this.canvas.hasPointerCapture(e.pointerId)) this.canvas.releasePointerCapture(e.pointerId);
		this.drag = null;
		this.canvas.style.cursor = 'crosshair';
	};

	private onLeave = () => {
		if (this.drag) return;
		this.hover = null;
		this.invalidate();
	};

	private onDbl = () => this.fit();

	/** keep at least a few bars on screen */
	private clampView() {
		const n = this.data.time.length;
		const span = this.plotW / this.spacing;
		this.right = Math.min(n - 1 + span - 3, Math.max(2, this.right));
	}

	// ---- drawing ----

	private draw() {
		const { ctx, w, h } = this;
		const d = this.data;
		ctx.fillStyle = C.bg;
		ctx.fillRect(0, 0, w, h);
		ctx.font = FONT;
		ctx.textBaseline = 'middle';

		const body = h - TIME_H;
		const macdH = this.showMacd && d.macd ? Math.round(body * 0.27) : 0;
		this.price = { top: 0, height: body - macdH, min: 0, max: 1 };
		this.macdPane = { top: body - macdH, height: macdH, min: -1, max: 1 };
		if (!d.time.length) {
			this.drawFrame(macdH);
			return;
		}

		const [from, to] = this.visible();
		this.scalePrice(from, to);
		if (macdH) this.scaleMacd(from, to);

		const labels = this.timeLabels(from, to);
		this.drawGrid(this.price, labels);
		if (macdH) this.drawGrid(this.macdPane, labels);

		ctx.save();
		ctx.beginPath();
		ctx.rect(0, 0, this.plotW, body);
		ctx.clip();
		this.drawVolume(from, to);
		this.drawCandles(from, to);
		for (const s of d.overlays) this.drawLine(this.price, s, from, to);
		if (macdH) this.drawMacd(from, to);
		this.drawLevels();
		ctx.restore();

		this.drawFrame(macdH);
		this.drawPriceAxis(this.price);
		if (macdH) this.drawPriceAxis(this.macdPane);
		this.drawTimeAxis(labels);
		this.drawAxisMarkers();
		this.drawCrosshair(from, to, macdH);
		this.drawLegend(macdH);
	}

	private scalePrice(from: number, to: number) {
		const d = this.data;
		let min = Infinity;
		let max = -Infinity;
		for (let i = from; i <= to; i++) {
			min = Math.min(min, d.low[i]);
			max = Math.max(max, d.high[i]);
			for (const s of d.overlays) {
				const v = s.values[i];
				if (v != null) {
					min = Math.min(min, v);
					max = Math.max(max, v);
				}
			}
		}
		if (!isFinite(min)) {
			min = 0;
			max = 1;
		}
		if (max - min < max * 1e-4) {
			max += max * 0.005 || 1;
			min -= min * 0.005 || 1;
		}
		// 8% headroom on top, bottom quarter for volume
		const range = max - min;
		const p = this.price;
		const usable = p.height * (1 - 0.08 - 0.25);
		const perPx = range / Math.max(1, usable);
		p.max = max + perPx * p.height * 0.08;
		p.min = min - perPx * p.height * 0.25;
	}

	private scaleMacd(from: number, to: number) {
		const m = this.data.macd!;
		let lo = 0;
		let hi = 0;
		for (let i = from; i <= to; i++) {
			for (const v of [m.macd[i], m.signal[i], m.hist[i]]) {
				if (v != null) {
					lo = Math.min(lo, v);
					hi = Math.max(hi, v);
				}
			}
		}
		if (hi === lo) hi = lo + 1e-6;
		const pad = (hi - lo) * 0.1;
		this.macdPane.min = lo - pad;
		this.macdPane.max = hi + pad;
	}

	private ticks(p: Pane): number[] {
		const count = Math.max(2, Math.floor(p.height / 42));
		const step = niceStep((p.max - p.min) / count);
		const out: number[] = [];
		for (let v = Math.ceil(p.min / step) * step; v <= p.max; v += step) out.push(Number(v.toPrecision(12)));
		return out;
	}

	private timeLabels(from: number, to: number): { i: number; text: string }[] {
		const d = this.data;
		const minGap = 80;
		const steps = d.daily ? [1, 2, 5, 10, 21, 42, 63, 126, 252] : [1, 2, 3, 5, 6, 10, 12, 15, 20, 30, 60, 120, 240, 480];
		const step = steps.find((s) => s * this.spacing >= minGap) ?? Math.ceil(minGap / this.spacing);
		const out: { i: number; text: string }[] = [];
		let prevDay = '';
		const startI = Math.ceil(from / step) * step;
		if (startI - step >= 0) prevDay = dayKey(d.time[startI - step]);
		for (let i = startI; i <= to; i += step) {
			const t = d.time[i];
			const day = dayKey(t);
			let text: string;
			if (d.daily) text = fmtDate(t, day.slice(0, 4) !== prevDay.slice(0, 4) && prevDay !== '');
			else text = day !== prevDay ? fmtDate(t, false) : fmtTime(t);
			prevDay = day;
			out.push({ i, text });
		}
		return out;
	}

	private drawGrid(p: Pane, labels: { i: number }[]) {
		const ctx = this.ctx;
		ctx.strokeStyle = C.grid;
		ctx.lineWidth = 1;
		ctx.beginPath();
		for (const v of this.ticks(p)) {
			const y = crisp(this.y(p, v));
			ctx.moveTo(0, y);
			ctx.lineTo(this.plotW, y);
		}
		for (const l of labels) {
			const x = crisp(this.x(l.i));
			ctx.moveTo(x, p.top);
			ctx.lineTo(x, p.top + p.height);
		}
		ctx.stroke();
	}

	private drawVolume(from: number, to: number) {
		const d = this.data;
		let max = 0;
		for (let i = from; i <= to; i++) max = Math.max(max, d.volume[i]);
		if (!max) return;
		const p = this.price;
		const base = p.top + p.height;
		const area = p.height * 0.2;
		const bw = Math.max(1, this.spacing * 0.7);
		for (let i = from; i <= to; i++) {
			const vh = (d.volume[i] / max) * area;
			const old = d.recorded?.[i];
			this.ctx.fillStyle = d.close[i] >= d.open[i] ? (old ? C.oldUpVol : C.upVol) : old ? C.oldDownVol : C.downVol;
			this.ctx.fillRect(this.x(i) - bw / 2, base - vh, bw, vh);
		}
	}

	private drawCandles(from: number, to: number) {
		const d = this.data;
		const ctx = this.ctx;
		const p = this.price;
		const bw = Math.max(1, Math.min(this.spacing * 0.7, this.spacing - 1));
		for (let i = from; i <= to; i++) {
			const up = d.close[i] >= d.open[i];
			ctx.fillStyle = ctx.strokeStyle = this.candleColor(i, up);
			const x = this.x(i);
			const yh = this.y(p, d.high[i]);
			const yl = this.y(p, d.low[i]);
			const yo = this.y(p, d.open[i]);
			const yc = this.y(p, d.close[i]);
			ctx.fillRect(Math.round(x) - 0.5, yh, 1, Math.max(1, yl - yh));
			const top = Math.min(yo, yc);
			ctx.fillRect(x - bw / 2, top, bw, Math.max(1, Math.abs(yc - yo)));
		}
	}

	private candleColor(i: number, up: boolean) {
		if (this.data.recorded?.[i]) return up ? C.oldUp : C.oldDown;
		return up ? C.up : C.down;
	}

	private drawLine(p: Pane, s: LineSeries, from: number, to: number) {
		const ctx = this.ctx;
		ctx.strokeStyle = s.color;
		ctx.lineWidth = s.width ?? 1;
		ctx.setLineDash(s.dash ?? []);
		ctx.beginPath();
		let pen = false;
		for (let i = Math.max(0, from - 1); i <= Math.min(this.data.time.length - 1, to + 1); i++) {
			const v = s.values[i];
			if (v == null) {
				pen = false;
				continue;
			}
			const x = this.x(i);
			const y = this.y(p, v);
			if (pen) ctx.lineTo(x, y);
			else ctx.moveTo(x, y);
			pen = true;
		}
		ctx.stroke();
		ctx.setLineDash([]);
	}

	private drawMacd(from: number, to: number) {
		const m = this.data.macd!;
		const p = this.macdPane;
		const ctx = this.ctx;
		const zero = this.y(p, 0);
		const bw = Math.max(1, this.spacing * 0.6);
		for (let i = from; i <= to; i++) {
			const h = m.hist[i];
			if (h == null) continue;
			const prev = i > 0 ? m.hist[i - 1] : null;
			const rising = prev == null || h >= prev;
			ctx.fillStyle =
				h >= 0 ? (rising ? 'rgba(34,197,94,.75)' : 'rgba(34,197,94,.4)') : rising ? 'rgba(239,68,68,.4)' : 'rgba(239,68,68,.75)';
			const y = this.y(p, h);
			ctx.fillRect(this.x(i) - bw / 2, Math.min(y, zero), bw, Math.max(1, Math.abs(zero - y)));
		}
		ctx.strokeStyle = C.border;
		ctx.beginPath();
		ctx.moveTo(0, crisp(zero));
		ctx.lineTo(this.plotW, crisp(zero));
		ctx.stroke();
		this.drawLine(p, { values: m.macd, color: C.macd }, from, to);
		this.drawLine(p, { values: m.signal, color: C.signal }, from, to);
	}

	private drawLevels() {
		const ctx = this.ctx;
		const p = this.price;
		for (const l of this.data.levels) {
			const y = crisp(this.y(p, l.price));
			if (y < p.top || y > p.top + p.height) continue;
			ctx.strokeStyle = l.color;
			ctx.setLineDash([5, 4]);
			ctx.beginPath();
			ctx.moveTo(0, y);
			ctx.lineTo(this.plotW, y);
			ctx.stroke();
			ctx.setLineDash([]);
			ctx.fillStyle = l.color;
			ctx.textAlign = 'right';
			ctx.fillText(l.title, this.plotW - 6, y - 8);
		}
	}

	private drawFrame(macdH: number) {
		const ctx = this.ctx;
		ctx.strokeStyle = C.border;
		ctx.lineWidth = 1;
		ctx.beginPath();
		ctx.moveTo(crisp(this.plotW), 0);
		ctx.lineTo(crisp(this.plotW), this.h);
		ctx.moveTo(0, crisp(this.h - TIME_H));
		ctx.lineTo(this.w, crisp(this.h - TIME_H));
		if (macdH) {
			ctx.moveTo(0, crisp(this.macdPane.top));
			ctx.lineTo(this.w, crisp(this.macdPane.top));
		}
		ctx.stroke();
	}

	private drawPriceAxis(p: Pane) {
		const ctx = this.ctx;
		ctx.fillStyle = C.text;
		ctx.textAlign = 'left';
		for (const v of this.ticks(p)) {
			const y = this.y(p, v);
			if (y < p.top + 6 || y > p.top + p.height - 6) continue;
			ctx.fillText(fmtNum(v, p === this.macdPane), this.plotW + 6, y);
		}
	}

	private drawTimeAxis(labels: { i: number; text: string }[]) {
		const ctx = this.ctx;
		ctx.fillStyle = C.text;
		ctx.textAlign = 'center';
		const y = this.h - TIME_H / 2;
		for (const l of labels) {
			const x = this.x(l.i);
			if (x < 20 || x > this.plotW - 20) continue;
			ctx.fillText(l.text, x, y);
		}
	}

	private axisLabel(y: number, text: string, bg: string, fg = '#fff') {
		const ctx = this.ctx;
		ctx.fillStyle = bg;
		ctx.fillRect(this.plotW + 1, y - 9, AXIS_W - 1, 18);
		ctx.fillStyle = fg;
		ctx.textAlign = 'left';
		ctx.fillText(text, this.plotW + 6, y);
	}

	/** last price and entry/stop/target labels on the price axis (pinned to the edge when off-screen) */
	private drawAxisMarkers() {
		const d = this.data;
		const p = this.price;
		const pin = (y: number) => Math.min(p.top + p.height - 9, Math.max(p.top + 9, y));
		for (const l of d.levels) this.axisLabel(pin(this.y(p, l.price)), fmtNum(l.price), l.color);
		const n = d.time.length - 1;
		const last = d.close[n];
		const y = this.y(p, last);
		if (y >= p.top && y <= p.top + p.height) {
			const color = last >= d.open[n] ? C.up : C.down;
			this.ctx.strokeStyle = color;
			this.ctx.setLineDash([1, 3]);
			this.ctx.beginPath();
			this.ctx.moveTo(0, crisp(y));
			this.ctx.lineTo(this.plotW, crisp(y));
			this.ctx.stroke();
			this.ctx.setLineDash([]);
			this.axisLabel(pin(y), fmtNum(last), color);
		}
	}

	private hoverIndex(): number | null {
		if (!this.hover || this.hover.x > this.plotW) return null;
		const i = this.index(this.hover.x);
		return i >= 0 && i < this.data.time.length ? i : null;
	}

	private drawCrosshair(from: number, to: number, macdH: number) {
		const i = this.hoverIndex();
		if (i == null || !this.hover || i < from || i > to) return;
		const ctx = this.ctx;
		const x = crisp(this.x(i));
		const { y } = this.hover;
		ctx.strokeStyle = C.cross;
		ctx.setLineDash([4, 4]);
		ctx.beginPath();
		ctx.moveTo(x, 0);
		ctx.lineTo(x, this.h - TIME_H);
		const pane = y < this.price.top + this.price.height ? this.price : macdH && y < this.h - TIME_H ? this.macdPane : null;
		if (pane) {
			ctx.moveTo(0, crisp(y));
			ctx.lineTo(this.plotW, crisp(y));
		}
		ctx.stroke();
		ctx.setLineDash([]);
		if (pane) this.axisLabel(y, fmtNum(this.value(pane, y), pane === this.macdPane), C.label);
		const t = this.data.time[i];
		const text = this.data.daily ? fmtDate(t, true) : `${fmtDate(t, false)} ${fmtTime(t)}`;
		ctx.font = FONT;
		const tw = ctx.measureText(text).width + 12;
		const bx = Math.min(this.plotW - tw, Math.max(0, x - tw / 2));
		ctx.fillStyle = C.label;
		ctx.fillRect(bx, this.h - TIME_H + 1, tw, TIME_H - 2);
		ctx.fillStyle = '#fff';
		ctx.textAlign = 'center';
		ctx.fillText(text, bx + tw / 2, this.h - TIME_H / 2);
	}

	private drawLegend(macdH: number) {
		const d = this.data;
		const i = this.hoverIndex() ?? d.time.length - 1;
		const ctx = this.ctx;
		ctx.textAlign = 'left';
		const up = d.close[i] >= d.open[i];
		const parts: [string, string][] = [
			['O ', fmtNum(d.open[i])],
			['H ', fmtNum(d.high[i])],
			['L ', fmtNum(d.low[i])],
			['C ', fmtNum(d.close[i])],
			['V ', fmtVol(d.volume[i])]
		];
		let x = 8;
		for (const [k, v] of parts) {
			ctx.fillStyle = C.text;
			ctx.fillText(k, x, 10);
			x += ctx.measureText(k).width;
			ctx.fillStyle = this.candleColor(i, up);
			ctx.fillText(v, x, 10);
			x += ctx.measureText(v).width + 10;
		}
		if (d.recorded?.[i]) {
			ctx.fillStyle = C.oldUp;
			ctx.fillText('recorded', x, 10);
		}
		if (macdH && d.macd) {
			const m = d.macd;
			const y = this.macdPane.top + 10;
			let mx = 8;
			for (const [label, v, color] of [
				['MACD 12 26 9', null, C.text],
				['', m.macd[i], C.macd],
				['', m.signal[i], C.signal],
				['', m.hist[i], (m.hist[i] ?? 0) >= 0 ? C.up : C.down]
			] as [string, number | null, string][]) {
				const s = label || (v == null ? '–' : fmtNum(v, true));
				ctx.fillStyle = color;
				ctx.fillText(s, mx, y);
				mx += ctx.measureText(s).width + 8;
			}
		}
	}
}

function crisp(v: number) {
	return Math.round(v) + 0.5;
}

function niceStep(raw: number): number {
	if (!(raw > 0) || !isFinite(raw)) return 1;
	const exp = Math.pow(10, Math.floor(Math.log10(raw)));
	const f = raw / exp;
	return (f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10) * exp;
}

export function fmtNum(v: number, small = false): string {
	if (!isFinite(v)) return '–';
	const a = Math.abs(v);
	const dec = small ? (a >= 1 ? 2 : a >= 0.01 ? 3 : 4) : a >= 1 ? 2 : 4;
	return v.toFixed(dec);
}

function fmtVol(v: number): string {
	if (v >= 1e9) return (v / 1e9).toFixed(2) + 'B';
	if (v >= 1e6) return (v / 1e6).toFixed(2) + 'M';
	if (v >= 1e3) return (v / 1e3).toFixed(1) + 'K';
	return String(Math.round(v));
}

function dayKey(t: number): string {
	const d = new Date(t * 1000);
	return `${d.getUTCFullYear()}-${d.getUTCMonth()}-${d.getUTCDate()}`;
}

function fmtDate(t: number, withYear: boolean): string {
	const d = new Date(t * 1000);
	return `${MONTHS[d.getUTCMonth()]} ${d.getUTCDate()}${withYear ? ` '${String(d.getUTCFullYear()).slice(2)}` : ''}`;
}

function fmtTime(t: number): string {
	const d = new Date(t * 1000);
	return `${String(d.getUTCHours()).padStart(2, '0')}:${String(d.getUTCMinutes()).padStart(2, '0')}`;
}

<script lang="ts">
	/**
	 * New York (exchange) time next to the chart: chart times are New York wall-clock time, not the browser's.
	 * Session phases as on the server (pre-market 4:00, regular 9:30–16:00, after-hours to 20:00 ET, weekdays).
	 * Exchange holidays are not modelled.
	 */
	import { onMount } from 'svelte';

	let now = $state(new Date());
	onMount(() => {
		const t = setInterval(() => (now = new Date()), 1000);
		return () => clearInterval(t);
	});

	const NY = 'America/New_York';
	const fmt = (d: Date, tz?: string, seconds = true) =>
		d.toLocaleTimeString('de-DE', { timeZone: tz, hour: '2-digit', minute: '2-digit', second: seconds ? '2-digit' : undefined });

	/** minutes since midnight and weekday (0 = Sunday) in New York */
	function nyParts(d: Date) {
		const p = new Intl.DateTimeFormat('en-US', { timeZone: NY, hourCycle: 'h23', weekday: 'short', hour: '2-digit', minute: '2-digit', second: '2-digit' }).formatToParts(d);
		const g = (t: string) => p.find((x) => x.type === t)?.value ?? '';
		const day = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].indexOf(g('weekday'));
		return { day, sec: Number(g('hour')) * 3600 + Number(g('minute')) * 60 + Number(g('second')) };
	}

	const PHASES = [
		{ from: 4 * 3600, to: 9.5 * 3600, label: 'Pre-market', cls: 'pre' },
		{ from: 9.5 * 3600, to: 16 * 3600, label: 'Open', cls: 'open' },
		{ from: 16 * 3600, to: 20 * 3600, label: 'After-hours', cls: 'pre' }
	];

	const info = $derived.by(() => {
		const { day, sec } = nyParts(now);
		const weekday = day >= 1 && day <= 5;
		const phase = weekday ? PHASES.find((p) => sec >= p.from && sec < p.to) : undefined;
		let next: { label: string; in: number };
		if (phase?.cls === 'open') next = { label: 'closes', in: phase.to - sec };
		else if (weekday && sec < 9.5 * 3600) next = { label: 'opens', in: 9.5 * 3600 - sec };
		else {
			// next weekday 9:30
			let days = 1;
			while (![1, 2, 3, 4, 5].includes((day + days) % 7)) days++;
			next = { label: 'opens', in: days * 86400 - sec + 9.5 * 3600 };
		}
		return { phase, next };
	});

	const dur = (s: number) => {
		const h = Math.floor(s / 3600);
		const m = Math.floor((s % 3600) / 60);
		return h >= 24 ? `${Math.floor(h / 24)}d ${h % 24}h` : h > 0 ? `${h}h ${m}m` : `${m}m ${Math.floor(s % 60)}s`;
	};
</script>

<div class="clock" title="Chart times are New York time (exchange time). Exchange holidays are not taken into account.">
	<span class="ny"><span class="muted">New York</span> <strong class="mono">{fmt(now, NY)}</strong></span>
	<span class="badge {info.phase?.cls ?? 'closed'}">{info.phase?.label ?? 'Closed'}</span>
	<span class="muted">{info.next.label} in {dur(info.next.in)}</span>
	<span class="muted local">· your time <span class="mono">{fmt(now, undefined, false)}</span></span>
</div>

<style>
	.clock {
		display: flex;
		align-items: center;
		gap: 8px;
		font-size: 12px;
		white-space: nowrap;
	}
	.ny strong {
		font-size: 14px;
	}
	.badge {
		padding: 1px 6px;
		border-radius: 4px;
		font-size: 11px;
		background: #2a3140;
		color: #9aa4b2;
	}
	.badge.open {
		background: rgba(34, 197, 94, 0.18);
		color: #22c55e;
	}
	.badge.pre {
		background: rgba(245, 158, 11, 0.18);
		color: #f59e0b;
	}
	@media (max-width: 700px) {
		.local {
			display: none;
		}
	}
</style>

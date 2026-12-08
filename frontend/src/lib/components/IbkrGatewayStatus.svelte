<script lang="ts">
	import { untrack } from 'svelte';
	import { api, errorText } from '$lib/api';

	/**
	 * The user's own IBKR gateway: started on sign-in, stopped on sign-out / when no window is open. The IBKR login
	 * (password + 2FA) happens on the gateway's own page, opened through the HTTPS login port.
	 */
	interface Status {
		managed: boolean;
		needed: boolean;
		running: boolean;
		authenticated: boolean | null;
		loginPort: number;
		message: string | null;
	}

	let status = $state<Status | null>(null);
	let error = $state('');

	async function refresh() {
		try {
			status = await api.get<Status>('/api/ibkr/gateway/status');
			error = '';
		} catch (e) {
			error = errorText(e);
		}
	}

	/** until then (after "Log in to IBKR") the status is polled quickly, to show the login as soon as it is done */
	let loginUntil = 0;

	/**
	 * Next poll: 3 s while the gateway starts or right after the login button, 30 s while waiting for a login
	 * nobody started, 60 s once connected. Not while the tab is hidden.
	 */
	function delay(s: Status | null) {
		if (!s || !s.managed || !s.needed) return 60000;
		if (!s.running || s.authenticated == null || Date.now() < loginUntil) return 3000;
		return s.authenticated ? 60000 : 30000;
	}

	$effect(() => {
		// untracked on purpose: reading `status` here would rerun the effect on every poll (a request loop)
		let timer: ReturnType<typeof setTimeout> | undefined;
		let stopped = false;
		const loop = async () => {
			if (!document.hidden) await refresh();
			if (!stopped) timer = setTimeout(loop, delay(untrack(() => status)));
		};
		const visible = () => {
			if (document.hidden || stopped) return;
			clearTimeout(timer);
			loop();
		};
		loop();
		document.addEventListener('visibilitychange', visible);
		return () => {
			stopped = true;
			clearTimeout(timer);
			document.removeEventListener('visibilitychange', visible);
		};
	});

	async function login() {
		// open the window right away (inside the click), otherwise popup blockers stop it after the await
		const w = window.open('about:blank', '_blank');
		loginUntil = Date.now() + 5 * 60_000;
		try {
			const t = await api.post<{ ticket: string; loginPort: number }>('/api/ibkr/gateway/ticket');
			const url = `https://${location.hostname}:${t.loginPort}/_md/start?t=${encodeURIComponent(t.ticket)}`;
			if (w) {
				w.opener = null;
				w.location.href = url;
			} else location.href = url;
		} catch (e) {
			w?.close();
			error = errorText(e);
		}
	}
</script>

{#if status?.managed && status.needed}
	<div class="gw">
		{#if !status.running || status.authenticated == null}
			<span class="dot wait"></span><span class="muted">IBKR gateway starting…</span>
		{:else if status.authenticated}
			<span class="dot on"></span><span class="muted">IBKR connected</span>
		{:else}
			<span class="dot"></span><span class="muted">IBKR not logged in</span>
			<button class="small primary" onclick={login} title="Opens your own IBKR gateway's login page (password + 2FA)">Log in to IBKR</button>
		{/if}
	</div>
{/if}
{#if error}<span class="error small">{error}</span>{/if}

<style>
	.gw {
		display: inline-flex;
		align-items: center;
		gap: 6px;
		margin-left: 8px;
	}
	.dot {
		width: 8px;
		height: 8px;
		border-radius: 50%;
		background: var(--down);
	}
	.dot.on {
		background: var(--up);
	}
	.dot.wait {
		background: var(--warn);
	}
	.small {
		font-size: 11px;
	}
</style>
